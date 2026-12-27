package dio.budgeting.infraestructure.http.v1;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.core.read.ListAppender;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import dio.budgeting.BudgetingApplication;
import dio.budgeting.TestUsers;
import dio.budgeting.application.port.out.PasswordHasher;
import dio.budgeting.domain.user.User;
import dio.budgeting.domain.user.UserRepository;
import dio.budgeting.infraestructure.security.V1UnhandledExceptionFilter;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.slf4j.LoggerFactory;
import org.springframework.ai.audio.transcription.TranscriptionModel;
import org.springframework.ai.audio.tts.TextToSpeechModel;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

@SpringBootTest(classes = BudgetingApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.ai.openai.api-key=test-key",
        "spring.docker.compose.enabled=false",
        "app.allowed-origins=https://app.example.com, https://mobile.example.com"
})
@Import(V1AuthAndAccountIT.BoomControllerConfig.class)
@Testcontainers
class V1AuthAndAccountIT {

    @Container
    private static final PostgreSQLContainer<?> POSTGRESQL = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("budgeting")
            .withUsername("app")
            .withPassword("app");

    private static HttpServer jwksServer;
    private static String supabaseBaseUrl;
    private static ECKey signingKey;
    private static ECKey wrongSigningKey;
    private static RSAKey rsaSigningKey;
    private static final AtomicInteger jwksRequestCount = new AtomicInteger();
    private static final AtomicInteger jwksRequestsAtStartup = new AtomicInteger(-1);
    private static volatile boolean jwksFail;
    private static volatile long jwksDelayMillis;
    private static volatile byte[] jwksJson;

    @BeforeAll
    static void startJwksServer() throws Exception {
        signingKey = new ECKeyGenerator(Curve.P_256).keyID("test-es256-key").generate();
        wrongSigningKey = new ECKeyGenerator(Curve.P_256).keyID("test-es256-key").generate();
        rsaSigningKey = new RSAKeyGenerator(2048).keyID("test-rsa-key").generate();

        jwksJson = new JWKSet(List.of(signingKey.toPublicJWK(), rsaSigningKey.toPublicJWK()))
                .toString()
                .getBytes(StandardCharsets.UTF_8);

        jwksServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        jwksServer.createContext("/auth/v1/.well-known/jwks.json", exchange -> {
            jwksRequestCount.incrementAndGet();
            long delayMillis = jwksDelayMillis;
            if (delayMillis > 0) {
                try {
                    Thread.sleep(delayMillis);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
            }
            if (jwksFail) {
                exchange.sendResponseHeaders(500, -1);
                exchange.close();
                return;
            }
            byte[] payload = jwksJson;
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, payload.length);
            exchange.getResponseBody().write(payload);
            exchange.close();
        });
        jwksServer.start();
        supabaseBaseUrl = "http://127.0.0.1:" + jwksServer.getAddress().getPort();
    }

    @AfterAll
    static void stopJwksServer() {
        if (jwksServer != null) {
            jwksServer.stop(0);
        }
    }

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRESQL::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRESQL::getUsername);
        registry.add("spring.datasource.password", POSTGRESQL::getPassword);
        registry.add("supabase.url", () -> supabaseBaseUrl);
    }

    @LocalServerPort
    private int port;

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private ApplicationContext applicationContext;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordHasher passwordHasher;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoBean(answers = Answers.RETURNS_DEEP_STUBS)
    private ChatClient chatClient;

    @MockitoBean
    private OpenAiChatModel openAiChatModel;

    @MockitoBean
    private TranscriptionModel transcriptionModel;

    @MockitoBean
    private TextToSpeechModel textToSpeechModel;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = webAppContextSetup(webApplicationContext)
                .apply(springSecurity())
                .build();
    }

    @Test
    void shouldNotFetchJwksAtStartupAndNotPublishGlobalCorsConfigurationSourceBean() {
        assertThat(applicationContext.getBeansOfType(UrlBasedCorsConfigurationSource.class)).isEmpty();
        assertThat(jwksRequestsAtStartup.get()).isZero();
    }

    @Test
    void shouldProvisionAccountAnd18ContractCategoriesOnFirstValidTokenWithoutSession() throws Exception {
        UUID sub = UUID.randomUUID();
        String token = signEs256(
                signingKey,
                sub.toString(),
                "  Alice.First@Example.COM ",
                supabaseBaseUrl + "/auth/v1",
                "authenticated",
                Instant.now().plusSeconds(300)
        );

        MvcResult result = mockMvc.perform(get("/v1/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.id").isString())
                .andExpect(jsonPath("$.email").value("alice.first@example.com"))
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
                .andReturn();

        assertThat(result.getRequest().getSession(false)).isNull();

        User created = userRepository.findByEmail("alice.first@example.com").orElseThrow();
        assertThat(created.password()).startsWith("$2");

        Integer categoryCount = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM public.user_category WHERE owner_id = ? AND deleted = false AND updated_at = 0",
                Integer.class,
                created.id()
        );
        assertThat(categoryCount).isEqualTo(18);
    }

    @Test
    void shouldReturnProblemJson401ForInvalidOrMissingTokens() throws Exception {
        String validSub = UUID.randomUUID().toString();
        String validIssuer = supabaseBaseUrl + "/auth/v1";
        Instant future = Instant.now().plusSeconds(300);

        List<String> invalidAuthHeaders = List.of(
                "",
                "Bearer not-a-jwt",
                "Bearer " + signEs256(signingKey, validSub, "exp@example.com", validIssuer, "authenticated", Instant.now().minusSeconds(120)),
                "Bearer " + signEs256(wrongSigningKey, validSub, "wrongsig@example.com", validIssuer, "authenticated", future),
                "Bearer " + signEs256(signingKey, validSub, "wrongiss@example.com", "https://other.supabase.co/auth/v1", "authenticated", future),
                "Bearer " + signEs256(signingKey, validSub, "wrongaud@example.com", validIssuer, "anon", future),
                "Bearer " + signRs256(rsaSigningKey, validSub, "rsa@example.com", validIssuer, "authenticated", future),
                "Bearer " + signHs256(validSub, "hs@example.com", validIssuer, "authenticated", future),
                "Bearer " + signEs256(signingKey, "not-a-uuid", "badsub@example.com", validIssuer, "authenticated", future),
                "Bearer " + signEs256(signingKey, "1-1-1-1-1", "loosesub@example.com", validIssuer, "authenticated", future),
                "Bearer " + signEs256(signingKey, validSub, null, validIssuer, "authenticated", future),
                "Bearer " + signEs256(signingKey, validSub, "   ", validIssuer, "authenticated", future),
                "Bearer " + signEs256(signingKey, validSub, "noexp@example.com", validIssuer, "authenticated", null)
        );

        for (String headerValue : invalidAuthHeaders) {
            var request = get("/v1/me");
            if (!headerValue.isEmpty()) {
                request.header(HttpHeaders.AUTHORIZATION, headerValue);
            }
            mockMvc.perform(request)
                    .andExpect(status().isUnauthorized())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.title").isNotEmpty())
                    .andExpect(jsonPath("$.status").value(401));
        }
    }

    @Test
    void shouldRejectEmailConflictWithoutLinkingOrLoggingPersonalData() throws Exception {
        String existingEmail = "legacy-" + UUID.randomUUID() + "@example.com";
        User existingWebUser = TestUsers.create(userRepository, passwordHasher, existingEmail, "secret-pass");

        UUID conflictingSub = UUID.randomUUID();
        String token = signEs256(
                signingKey,
                conflictingSub.toString(),
                existingEmail.toUpperCase(),
                supabaseBaseUrl + "/auth/v1",
                "authenticated",
                Instant.now().plusSeconds(300)
        );

        Logger rootLogger = (Logger) LoggerFactory.getLogger("dio.budgeting");
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        rootLogger.addAppender(appender);
        try {
            mockMvc.perform(get("/v1/me")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                    .andExpect(status().isUnauthorized())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.title").isNotEmpty())
                    .andExpect(jsonPath("$.status").value(401));
        } finally {
            rootLogger.detachAppender(appender);
        }

        UUID storedSub = jdbcTemplate.queryForObject(
                "SELECT sub FROM public.app_user WHERE id = ?",
                UUID.class,
                existingWebUser.id()
        );
        assertThat(storedSub).isNull();

        List<ILoggingEvent> warnings = appender.list.stream()
                .filter(event -> event.getLevel().isGreaterOrEqual(Level.WARN))
                .toList();
        assertThat(warnings).isNotEmpty();
        assertThat(warnings).allSatisfy(event -> {
            assertThat(event.getFormattedMessage()).doesNotContain(existingEmail);
            assertThat(event.getFormattedMessage()).doesNotContain(conflictingSub.toString());
        });
    }

    @Test
    void shouldIsolateWebSessionAndV1BearerTokenChains() throws Exception {
        String webEmail = "web-" + UUID.randomUUID() + "@example.com";
        TestUsers.create(userRepository, passwordHasher, webEmail, "web-password");

        MvcResult loginResult = mockMvc.perform(post("/auth/login")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"web-password"}
                                """.formatted(webEmail)))
                .andExpect(status().isOk())
                .andReturn();
        MockHttpSession webSession = (MockHttpSession) loginResult.getRequest().getSession(false);
        assertThat(webSession).isNotNull();

        mockMvc.perform(get("/v1/me").session(webSession))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(401));

        String bearerToken = signEs256(
                signingKey,
                UUID.randomUUID().toString(),
                "v1only-" + UUID.randomUUID() + "@example.com",
                supabaseBaseUrl + "/auth/v1",
                "authenticated",
                Instant.now().plusSeconds(300)
        );
        mockMvc.perform(get("/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + bearerToken))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void shouldApplyCorsOnlyToV1ConfiguredOriginsWithoutCredentials() throws Exception {
        mockMvc.perform(options("/v1/me")
                        .header(HttpHeaders.ORIGIN, "https://app.example.com")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "https://app.example.com"))
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS));

        mockMvc.perform(options("/v1/me")
                        .header(HttpHeaders.ORIGIN, "https://evil.example.com")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET"))
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));

        mockMvc.perform(options("/auth/me")
                        .header(HttpHeaders.ORIGIN, "https://app.example.com")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET"))
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
    }

    @Test
    void shouldReturnProblemJson404And500ForNonAuthErrorsOnV1InsteadOf401() throws Exception {
        String token = signEs256(
                signingKey,
                UUID.randomUUID().toString(),
                "errors-" + UUID.randomUUID() + "@example.com",
                supabaseBaseUrl + "/auth/v1",
                "authenticated",
                Instant.now().plusSeconds(300)
        );

        mockMvc.perform(get("/v1/unknown-route")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.title").isNotEmpty())
                .andExpect(jsonPath("$.status").value(404));

        mockMvc.perform(get("/v1/test-boom")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isInternalServerError())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.title").isNotEmpty())
                .andExpect(jsonPath("$.status").value(500));
    }

    @Test
    void shouldReturnProblemJson405And406OnFrameworkErrors() throws Exception {
        HttpClient client = HttpClient.newHttpClient();
        String validToken = signEs256(
                signingKey, UUID.randomUUID().toString(), "method-" + UUID.randomUUID() + "@example.com",
                supabaseBaseUrl + "/auth/v1", "authenticated", Instant.now().plusSeconds(300)
        );

        HttpResponse<String> postResp = client.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/v1/me"))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken)
                        .POST(HttpRequest.BodyPublishers.noBody()).build(),
                HttpResponse.BodyHandlers.ofString()
        );
        assertThat(postResp.statusCode()).isEqualTo(405);
        assertThat(postResp.headers().firstValue(HttpHeaders.CONTENT_TYPE).orElse("")).startsWith(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        assertThat(postResp.headers().firstValue(HttpHeaders.ALLOW).orElse("")).contains("GET");
        assertThat(postResp.body()).contains("\"status\":405").contains("\"title\"");

        HttpResponse<String> notAcceptableResp = client.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/v1/me"))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken)
                        .header(HttpHeaders.ACCEPT, MediaType.TEXT_PLAIN_VALUE)
                        .GET().build(),
                HttpResponse.BodyHandlers.ofString()
        );
        assertThat(notAcceptableResp.statusCode()).isEqualTo(406);
        assertThat(notAcceptableResp.headers().firstValue(HttpHeaders.CONTENT_TYPE).orElse("")).startsWith(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        assertThat(notAcceptableResp.body()).contains("\"status\":406").contains("\"title\"");
    }

    @Test
    void shouldAcceptValidTokenWhenJwksRespondsAfterOneAndAHalfSeconds() throws Exception {
        HttpClient client = HttpClient.newHttpClient();
        ECKey slowKey = new ECKeyGenerator(Curve.P_256).keyID("slow-kid-" + UUID.randomUUID()).generate();
        String email = "slow-jwks-" + UUID.randomUUID() + "@example.com";
        String token = signEs256(
                slowKey,
                UUID.randomUUID().toString(),
                email,
                supabaseBaseUrl + "/auth/v1",
                "authenticated",
                Instant.now().plusSeconds(300)
        );
        byte[] previousJwks = jwksJson;
        int requestsBefore = jwksRequestCount.get();
        jwksJson = new JWKSet(List.of(signingKey.toPublicJWK(), rsaSigningKey.toPublicJWK(), slowKey.toPublicJWK()))
                .toString()
                .getBytes(StandardCharsets.UTF_8);
        jwksDelayMillis = 1500L;
        try {
            HttpResponse<String> response = client.send(
                    HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/v1/me"))
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                            .GET()
                            .build(),
                    HttpResponse.BodyHandlers.ofString()
            );
            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.headers().firstValue(HttpHeaders.CONTENT_TYPE).orElse(""))
                    .startsWith(MediaType.APPLICATION_JSON_VALUE);
            assertThat(response.body()).contains("\"email\":\"" + email + "\"");
            assertThat(jwksRequestCount.get()).isGreaterThan(requestsBefore);
        } finally {
            jwksDelayMillis = 0L;
            jwksJson = previousJwks;
        }
    }

    @Test
    void shouldReturnLoggedProblemJson500OnJwksOutageInsteadOf401() throws Exception {
        HttpClient client = HttpClient.newHttpClient();
        ECKey uncachedKey = new ECKeyGenerator(Curve.P_256).keyID("outage-kid-" + UUID.randomUUID()).generate();
        String outageToken = signEs256(
                uncachedKey, UUID.randomUUID().toString(), "outage@example.com",
                supabaseBaseUrl + "/auth/v1", "authenticated", Instant.now().plusSeconds(300)
        );
        Logger filterLogger = (Logger) LoggerFactory.getLogger(V1UnhandledExceptionFilter.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        filterLogger.addAppender(appender);
        jwksFail = true;
        try {
            HttpResponse<String> outageResp = client.send(
                    HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/v1/me"))
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + outageToken)
                            .GET().build(),
                    HttpResponse.BodyHandlers.ofString()
            );
            assertThat(outageResp.statusCode()).isEqualTo(500);
            assertThat(outageResp.headers().firstValue(HttpHeaders.CONTENT_TYPE).orElse("")).startsWith(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
            assertThat(outageResp.body()).isEqualTo("{\"title\":\"Internal Server Error\",\"status\":500}");
            assertThat(appender.list).anyMatch(e -> e.getLevel().isGreaterOrEqual(Level.ERROR));
        } finally {
            jwksFail = false;
            filterLogger.detachAppender(appender);
        }
    }

    @Test
    void shouldCreateSingleAccountAnd18CategoriesForConcurrentFirstRequests() throws Exception {
        UUID sub = UUID.randomUUID();
        String email = "concurrent-" + sub + "@example.com";
        String token = signEs256(
                signingKey,
                sub.toString(),
                email,
                supabaseBaseUrl + "/auth/v1",
                "authenticated",
                Instant.now().plusSeconds(300)
        );

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        Logger rootLogger = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        ListAppender<ILoggingEvent> rootAppender = new ListAppender<>();
        rootAppender.start();
        rootLogger.addAppender(rootAppender);
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Callable<MvcResult> task = () -> {
                ready.countDown();
                go.await();
                return mockMvc.perform(get("/v1/me")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                        .andReturn();
            };

            Future<MvcResult> first = executor.submit(task);
            Future<MvcResult> second = executor.submit(task);
            ready.await();
            go.countDown();

            MvcResult r1 = first.get();
            MvcResult r2 = second.get();

            assertThat(r1.getResponse().getStatus()).isEqualTo(200);
            assertThat(r2.getResponse().getStatus()).isEqualTo(200);
            assertThat(r1.getResponse().getContentAsString()).isEqualTo(r2.getResponse().getContentAsString());
        } finally {
            rootLogger.detachAppender(rootAppender);
            rootAppender.stop();
        }

        assertNoLogContains(rootAppender.list, email);
        assertNoLogContains(rootAppender.list, sub.toString());

        Integer userCount = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM public.app_user WHERE sub = ?",
                Integer.class,
                sub
        );
        assertThat(userCount).isEqualTo(1);

        Integer categoryCount = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM public.user_category c JOIN public.app_user u ON u.id = c.owner_id WHERE u.sub = ?",
                Integer.class,
                sub
        );
        assertThat(categoryCount).isEqualTo(18);
    }

    @Test
    void shouldRejectEmailConflictWithExistingAccountHavingDifferentSub() throws Exception {
        UUID firstSub = UUID.randomUUID();
        UUID secondSub = UUID.randomUUID();
        String email = "conflict-sub-" + UUID.randomUUID() + "@example.com";

        String firstToken = signEs256(signingKey, firstSub.toString(), email, supabaseBaseUrl + "/auth/v1", "authenticated", Instant.now().plusSeconds(300));
        String secondToken = signEs256(signingKey, secondSub.toString(), email, supabaseBaseUrl + "/auth/v1", "authenticated", Instant.now().plusSeconds(300));

        mockMvc.perform(get("/v1/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + firstToken))
                .andExpect(status().isOk());

        Logger rootLogger = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        ListAppender<ILoggingEvent> rootAppender = new ListAppender<>();
        rootAppender.start();
        rootLogger.addAppender(rootAppender);
        try {
            mockMvc.perform(get("/v1/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + secondToken))
                    .andExpect(status().isUnauthorized())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.status").value(401));
        } finally {
            rootLogger.detachAppender(rootAppender);
            rootAppender.stop();
        }

        assertNoLogContains(rootAppender.list, email);
        assertNoLogContains(rootAppender.list, firstSub.toString());
        assertNoLogContains(rootAppender.list, secondSub.toString());

        assertThat(userRepository.findBySub(secondSub)).isEmpty();
        assertThat(userRepository.findByEmail(email).orElseThrow().sub()).isEqualTo(firstSub);
    }

    @Test
    void shouldPreserveSubAcrossWebWeeklyBudgetUpdate() throws Exception {
        UUID sub = UUID.randomUUID();
        String email = "web-preserve-" + UUID.randomUUID() + "@example.com";
        String token = signEs256(signingKey, sub.toString(), email, supabaseBaseUrl + "/auth/v1", "authenticated", Instant.now().plusSeconds(300));

        mockMvc.perform(get("/v1/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk());

        User provisioned = userRepository.findBySub(sub).orElseThrow();
        userRepository.save(new User(
                provisioned.id(),
                provisioned.email(),
                passwordHasher.encode("known-web-pass"),
                provisioned.role(),
                provisioned.weeklyBudgetAmount(),
                provisioned.sub()
        ));

        MvcResult login = mockMvc.perform(post("/auth/login")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"known-web-pass"}
                                """.formatted(email)))
                .andExpect(status().isOk())
                .andReturn();
        MockHttpSession session = (MockHttpSession) login.getRequest().getSession(false);
        assertThat(session).isNotNull();

        mockMvc.perform(put("/auth/me/weekly-budget")
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":15000.00}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.amount").value(15000.00));

        User afterUpdate = userRepository.findByEmail(email).orElseThrow();
        assertThat(afterUpdate.sub()).isEqualTo(sub);
    }

    private static void assertNoLogContains(List<ILoggingEvent> events, String sensitiveValue) {
        for (ILoggingEvent event : events) {
            assertThat(event.getFormattedMessage())
                    .as("Log message from %s must not contain sensitive value", event.getLoggerName())
                    .doesNotContain(sensitiveValue);
            IThrowableProxy throwable = event.getThrowableProxy();
            while (throwable != null) {
                assertThat(throwable.getMessage())
                        .as("Throwable message from %s must not contain sensitive value", event.getLoggerName())
                        .doesNotContain(sensitiveValue);
                throwable = throwable.getCause();
            }
        }
    }

    private static String signEs256(ECKey key,
                                    String sub,
                                    String email,
                                    String issuer,
                                    String audience,
                                    Instant expiresAt) throws Exception {
        JWTClaimsSet.Builder claims = new JWTClaimsSet.Builder()
                .subject(sub)
                .issuer(issuer)
                .audience(audience)
                .issueTime(Date.from(Instant.now().minusSeconds(10)));
        if (expiresAt != null) {
            claims.expirationTime(Date.from(expiresAt));
        }
        if (email != null) {
            claims.claim("email", email);
        }
        SignedJWT jwt = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.ES256).keyID(key.getKeyID()).build(),
                claims.build()
        );
        jwt.sign(new ECDSASigner(key));
        return jwt.serialize();
    }

    private static String signRs256(RSAKey key,
                                    String sub,
                                    String email,
                                    String issuer,
                                    String audience,
                                    Instant expiresAt) throws Exception {
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .subject(sub)
                .claim("email", email)
                .issuer(issuer)
                .audience(audience)
                .expirationTime(Date.from(expiresAt))
                .build();
        SignedJWT jwt = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(),
                claims
        );
        jwt.sign(new RSASSASigner(key));
        return jwt.serialize();
    }

    private static String signHs256(String sub,
                                    String email,
                                    String issuer,
                                    String audience,
                                    Instant expiresAt) throws Exception {
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .subject(sub)
                .claim("email", email)
                .issuer(issuer)
                .audience(audience)
                .expirationTime(Date.from(expiresAt))
                .build();
        SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims);
        jwt.sign(new MACSigner("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8)));
        return jwt.serialize();
    }

    @TestConfiguration
    static class BoomControllerConfig {
        @Bean
        StartupJwksRecorder startupJwksRecorder() {
            return new StartupJwksRecorder();
        }

        static class StartupJwksRecorder {
            @EventListener(ApplicationReadyEvent.class)
            void onReady() {
                jwksRequestsAtStartup.compareAndSet(-1, jwksRequestCount.get());
            }
        }

        @RestController
        @RequestMapping("/v1")
        static class TestBoomController {
            @GetMapping("/test-boom")
            String boom() {
                throw new IllegalStateException("simulated failure");
            }
        }
    }
}
