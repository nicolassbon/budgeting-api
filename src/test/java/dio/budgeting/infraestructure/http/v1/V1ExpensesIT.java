package dio.budgeting.infraestructure.http.v1;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import dio.budgeting.BudgetingApplication;
import dio.budgeting.application.port.out.PasswordHasher;
import dio.budgeting.domain.user.User;
import dio.budgeting.domain.user.UserRepository;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.springframework.ai.audio.transcription.TranscriptionModel;
import org.springframework.ai.audio.tts.TextToSpeechModel;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

@SpringBootTest(classes = BudgetingApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.ai.openai.api-key=test-key",
        "spring.docker.compose.enabled=false"
})
@Import(V1ExpensesIT.MutableClockConfig.class)
@Testcontainers
class V1ExpensesIT {

    private static final ZoneId BUENOS_AIRES = ZoneId.of("America/Argentina/Buenos_Aires");
    private static final Instant INITIAL_NOW = Instant.parse("2026-03-15T15:00:00Z");

    @Container
    private static final PostgreSQLContainer<?> POSTGRESQL = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("budgeting")
            .withUsername("app")
            .withPassword("app");

    private static HttpServer jwksServer;
    private static String supabaseBaseUrl;
    private static ECKey signingKey;

    @BeforeAll
    static void startJwksServer() throws Exception {
        signingKey = new ECKeyGenerator(Curve.P_256)
                .keyID("v1-expenses-key")
                .algorithm(JWSAlgorithm.ES256)
                .generate();

        byte[] jwksJson = new JWKSet(List.of(signingKey.toPublicJWK()))
                .toString()
                .getBytes(StandardCharsets.UTF_8);

        jwksServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        jwksServer.createContext("/auth/v1/.well-known/jwks.json", exchange -> {
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, jwksJson.length);
            exchange.getResponseBody().write(jwksJson);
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
    static void registerProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRESQL::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRESQL::getUsername);
        registry.add("spring.datasource.password", POSTGRESQL::getPassword);
        registry.add("supabase.url", () -> supabaseBaseUrl);
    }

    @MockitoBean(answers = Answers.RETURNS_DEEP_STUBS)
    private ChatClient.Builder chatClientBuilder;

    @MockitoBean
    private OpenAiChatModel openAiChatModel;

    @MockitoBean
    private TranscriptionModel transcriptionModel;

    @MockitoBean
    private TextToSpeechModel textToSpeechModel;

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordHasher passwordHasher;

    @Autowired
    private MutableClock clock;

    @LocalServerPort
    private int port;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        clock.set(INITIAL_NOW);
        mockMvc = webAppContextSetup(context)
                .apply(springSecurity())
                .build();
        jdbcTemplate.execute("TRUNCATE TABLE expense_change_log, password_reset_token, user_category, transaction_entity, app_user RESTART IDENTITY CASCADE");
    }

    @Test
    void shouldRejectInvalidGetAndPutRequestsWith400ProblemJsonNamingFieldWithoutRepeatingValueAndLeavingStateUnchanged() throws Exception {
        String token = tokenFor(UUID.randomUUID(), "validation@example.com");
        UUID validId = UUID.randomUUID();
        long now = clock.millis();

        // Seed one valid expense so we can prove rejected requests never mutate stored data or change log
        mockMvc.perform(put("/v1/expenses/{id}", validId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(expenseJson(validId.toString(), "Seeded", 1500, "ARS", "comida", "2026-03-10", false, now - 10_000)))
                .andExpect(status().isOk());

        // GET validation cases
        assertBadRequest(get("/v1/expenses").param("to", "2026-03-31"), token, "from", null);
        assertBadRequest(get("/v1/expenses").param("from", "2026-03-01"), token, "to", null);
        assertBadRequest(get("/v1/expenses").param("from", "2026-02-30").param("to", "2026-03-31"), token, "from", "2026-02-30");
        assertBadRequest(get("/v1/expenses").param("from", "2026-03-01").param("to", "2026-02-29"), token, "to", "2026-02-29");
        assertBadRequest(get("/v1/expenses").param("from", "0000-01-01").param("to", "2026-03-31"), token, "from", "0000-01-01");
        assertBadRequest(get("/v1/expenses").param("from", "2026-03-01").param("to", "0000-01-01"), token, "to", "0000-01-01");
        assertBadRequest(get("/v1/expenses").param("from", "2026-03-01").param("to", "2026-03-31").param("categoryId", "BAD_CAT"), token, "categoryId", "BAD_CAT");
        assertBadRequest(get("/v1/expenses").param("from", "2026-03-01").param("to", "2026-03-31").param("categoryId", "cat\u0000x"), token, "categoryId", "cat\u0000x");

        // PUT path loose UUID
        assertBadRequest(put("/v1/expenses/1-1-1-1-1")
                .contentType(MediaType.APPLICATION_JSON)
                .content(expenseJson("1-1-1-1-1", "Bad uuid", 100, "ARS", "comida", "2026-03-10", false, now)), token, "id", "1-1-1-1-1");

        // PUT body id different from path
        UUID otherId = UUID.randomUUID();
        assertBadRequest(put("/v1/expenses/{id}", validId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(expenseJson(otherId.toString(), "Mismatch", 100, "ARS", "comida", "2026-03-10", false, now)), token, "id", otherId.toString());

        // Missing field
        assertBadRequest(put("/v1/expenses/{id}", validId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"id":"%s","amountCents":100,"currency":"ARS","categoryId":"comida","day":"2026-03-10","deleted":false,"updatedAt":%d}
                        """.formatted(validId, now)), token, "description", null);

        // Null field
        assertBadRequest(put("/v1/expenses/{id}", validId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"id":"%s","description":null,"amountCents":100,"currency":"ARS","categoryId":"comida","day":"2026-03-10","deleted":false,"updatedAt":%d}
                        """.formatted(validId, now)), token, "description", null);

        // Number sent as text
        assertBadRequest(put("/v1/expenses/{id}", validId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"id":"%s","description":"Text num","amountCents":"12345","currency":"ARS","categoryId":"comida","day":"2026-03-10","deleted":false,"updatedAt":%d}
                        """.formatted(validId, now)), token, "amountCents", "12345");

        // Decimal number (both fractional and .0)
        assertBadRequest(put("/v1/expenses/{id}", validId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"id":"%s","description":"Dec","amountCents":123.5,"currency":"ARS","categoryId":"comida","day":"2026-03-10","deleted":false,"updatedAt":%d}
                        """.formatted(validId, now)), token, "amountCents", "123.5");
        assertBadRequest(put("/v1/expenses/{id}", validId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"id":"%s","description":"DecZero","amountCents":123.0,"currency":"ARS","categoryId":"comida","day":"2026-03-10","deleted":false,"updatedAt":%d}
                        """.formatted(validId, now)), token, "amountCents", "123.0");

        // Amount out of range
        assertBadRequest(put("/v1/expenses/{id}", validId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(expenseJson(validId.toString(), "Zero", 0, "ARS", "comida", "2026-03-10", false, now)), token, "amountCents", null);
        assertBadRequest(put("/v1/expenses/{id}", validId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(expenseJson(validId.toString(), "TooBig", 99_999_999_901L, "ARS", "comida", "2026-03-10", false, now)), token, "amountCents", "99999999901");

        // Lowercase enum
        assertBadRequest(put("/v1/expenses/{id}", validId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(expenseJson(validId.toString(), "Lower currency", 100, "ars", "comida", "2026-03-10", false, now)), token, "currency", "ars");

        // Non-existent day
        assertBadRequest(put("/v1/expenses/{id}", validId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(expenseJson(validId.toString(), "Bad day", 100, "ARS", "comida", "2026-02-30", false, now)), token, "day", "2026-02-30");
        assertBadRequest(put("/v1/expenses/{id}", validId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(expenseJson(validId.toString(), "Year zero", 100, "ARS", "comida", "0000-01-01", false, now)), token, "day", "0000-01-01");

        // NUL character in text
        assertBadRequest(put("/v1/expenses/{id}", validId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"id":"%s","description":"secret\\u0000nul","amountCents":100,"currency":"ARS","categoryId":"comida","day":"2026-03-10","deleted":false,"updatedAt":%d}
                        """.formatted(validId, now)), token, "description", "secret");

        // Over 200 code points (201 emojis)
        String tooManyEmojis = "\uD83D\uDE00".repeat(201);
        assertBadRequest(put("/v1/expenses/{id}", validId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(expenseJson(validId.toString(), tooManyEmojis, 100, "ARS", "comida", "2026-03-10", false, now)), token, "description", "\uD83D\uDE00");

        // Negative updatedAt
        assertBadRequest(put("/v1/expenses/{id}", validId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(expenseJson(validId.toString(), "Neg time", 100, "ARS", "comida", "2026-03-10", false, -5)), token, "updatedAt", "-5");

        // String boolean
        assertBadRequest(put("/v1/expenses/{id}", validId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"id":"%s","description":"Str bool","amountCents":100,"currency":"ARS","categoryId":"comida","day":"2026-03-10","deleted":"false","updatedAt":%d}
                        """.formatted(validId, now)), token, "deleted", "false");

        // Stored data and change log must remain completely unchanged
        Integer txCount = jdbcTemplate.queryForObject("SELECT count(*) FROM transaction_entity", Integer.class);
        Integer logCount = jdbcTemplate.queryForObject("SELECT count(*) FROM expense_change_log", Integer.class);
        String storedDesc = jdbcTemplate.queryForObject("SELECT description FROM transaction_entity WHERE external_id = ?", String.class, validId);
        assertThat(txCount).isEqualTo(1);
        assertThat(logCount).isZero();
        assertThat(storedDesc).isEqualTo("Seeded");

        // 200 emoji characters (= 400 UTF-16 units) AND unknown extra fields MUST be accepted
        String exact200Emojis = "\uD83D\uDE00".repeat(200);
        UUID emojiId = UUID.randomUUID();
        mockMvc.perform(put("/v1/expenses/{id}", emojiId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"id":"%s","description":"%s","amountCents":500,"currency":"USD","categoryId":"custom-cat-1","day":"2026-03-11","deleted":false,"updatedAt":%d,"unknownField":"ignored"}
                                """.formatted(emojiId, exact200Emojis, now)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.description").value(exact200Emojis))
                .andExpect(jsonPath("$.currency").value("USD"));
    }

    @Test
    void shouldReturn405And415ProblemJsonThroughRealServerWithoutReturning401() throws Exception {
        String token = tokenFor(UUID.randomUUID(), "http-status@example.com");
        HttpClient client = HttpClient.newHttpClient();

        HttpResponse<String> postResp = client.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/v1/expenses"))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                        .POST(HttpRequest.BodyPublishers.ofString("{}"))
                        .build(),
                HttpResponse.BodyHandlers.ofString()
        );
        assertThat(postResp.statusCode()).isEqualTo(405);
        assertThat(postResp.headers().firstValue(HttpHeaders.CONTENT_TYPE).orElse("")).contains("application/problem+json");
        assertThat(postResp.body()).contains("\"status\":405");

        HttpResponse<String> wrongMediaResp = client.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/v1/expenses/" + UUID.randomUUID()))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .header(HttpHeaders.CONTENT_TYPE, MediaType.TEXT_PLAIN_VALUE)
                        .PUT(HttpRequest.BodyPublishers.ofString("not json"))
                        .build(),
                HttpResponse.BodyHandlers.ofString()
        );
        assertThat(wrongMediaResp.statusCode()).isEqualTo(415);
        assertThat(wrongMediaResp.headers().firstValue(HttpHeaders.CONTENT_TYPE).orElse("")).contains("application/problem+json");
        assertThat(wrongMediaResp.body()).contains("\"status\":415");
    }

    @Test
    void shouldListExpensesWithInclusiveBoundsStableOrderingCategoryFilterDeletedExclusionAndFromAfterToEmpty() throws Exception {
        String token = tokenFor(UUID.randomUUID(), "list@example.com");
        String otherToken = tokenFor(UUID.randomUUID(), "other@example.com");

        UUID idLow = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID idHigh = UUID.fromString("00000000-0000-0000-0000-000000000002");
        UUID idNewerUpdated = UUID.fromString("00000000-0000-0000-0000-000000000003");
        UUID idBoundStart = UUID.fromString("00000000-0000-0000-0000-000000000004");
        UUID idBoundEnd = UUID.fromString("00000000-0000-0000-0000-000000000005");
        UUID idOutsideBefore = UUID.fromString("00000000-0000-0000-0000-000000000006");
        UUID idDeleted = UUID.fromString("00000000-0000-0000-0000-000000000007");
        UUID idOtherOwner = UUID.fromString("00000000-0000-0000-0000-000000000008");

        putExpense(token, idLow, "Same day tie low", 1000, "ARS", "comida", "2026-03-10", false, 5000);
        putExpense(token, idHigh, "Same day tie high", 1100, "ARS", "comida", "2026-03-10", false, 5000);
        putExpense(token, idNewerUpdated, "Same day newer updated", 1200, "ARS", "transporte", "2026-03-10", false, 6000);
        putExpense(token, idBoundStart, "Start bound", 1300, "ARS", "comida", "2026-03-01", false, 4000);
        putExpense(token, idBoundEnd, "End bound", 1400, "USD", "comida", "2026-03-31", false, 4000);
        putExpense(token, idOutsideBefore, "Before range", 1500, "ARS", "comida", "2026-02-28", false, 4000);
        putExpense(token, idDeleted, "Deleted one", 1600, "ARS", "comida", "2026-03-15", true, 4000);
        putExpense(otherToken, idOtherOwner, "Other person", 9999, "ARS", "comida", "2026-03-15", false, 4000);

        // Full inclusive range: newest day first, then updatedAt desc, then id desc
        mockMvc.perform(get("/v1/expenses")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .param("from", "2026-03-01")
                        .param("to", "2026-03-31"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(5))
                .andExpect(jsonPath("$.items[0].id").value(idBoundEnd.toString()))
                .andExpect(jsonPath("$.items[1].id").value(idNewerUpdated.toString()))
                .andExpect(jsonPath("$.items[2].id").value(idHigh.toString()))
                .andExpect(jsonPath("$.items[3].id").value(idLow.toString()))
                .andExpect(jsonPath("$.items[4].id").value(idBoundStart.toString()));

        // Filter by categoryId
        mockMvc.perform(get("/v1/expenses")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .param("from", "2026-03-01")
                        .param("to", "2026-03-31")
                        .param("categoryId", "transporte"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(idNewerUpdated.toString()));

        // from after to -> empty list
        mockMvc.perform(get("/v1/expenses")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .param("from", "2026-03-31")
                        .param("to", "2026-03-01"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isArray())
                .andExpect(jsonPath("$.items.length()").value(0));
    }

    @Test
    void shouldApplyPutConflictRulesInOrderLogDiscardsAndReplacementsHandleIdempotencyAndIsolateOwners() throws Exception {
        String aliceToken = tokenFor(UUID.randomUUID(), "alice-put@example.com");
        String bobToken = tokenFor(UUID.randomUUID(), "bob-put@example.com");
        UUID id = UUID.randomUUID();

        // 1. Future updatedAt clamped to server clock (Rule 5)
        long serverNow = clock.millis();
        long farFuture = serverNow + 3_600_000L;
        MvcResult createResult = mockMvc.perform(put("/v1/expenses/{id}", id)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(expenseJson(id.toString(), "Initial", 2000, "ARS", "comida", "2026-03-12", false, farFuture)))
                .andExpect(status().isOk())
                .andReturn();

        Long storedUpdatedAt = jdbcTemplate.queryForObject(
                "SELECT updated_at FROM transaction_entity WHERE external_id = ?", Long.class, id);
        assertThat(storedUpdatedAt).isEqualTo(serverNow);
        assertThat(createResult.getResponse().getContentAsString()).contains("\"updatedAt\":" + storedUpdatedAt);

        // occurred_at is 12:00 America/Argentina/Buenos_Aires of 2026-03-12
        Timestamp initialOccurredAt = jdbcTemplate.queryForObject(
                "SELECT occurred_at FROM transaction_entity WHERE external_id = ?", Timestamp.class, id);
        assertThat(initialOccurredAt.toInstant())
                .isEqualTo(LocalDate.of(2026, 3, 12).atTime(12, 0).atZone(BUENOS_AIRES).toInstant());
        assertThat(countChangeLogs()).isZero();

        // 2. Identical repeat changes nothing and logs nothing
        mockMvc.perform(put("/v1/expenses/{id}", id)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(expenseJson(id.toString(), "Initial", 2000, "ARS", "comida", "2026-03-12", false, storedUpdatedAt)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.description").value("Initial"));
        assertThat(countChangeLogs()).isZero();

        // 3. Tie on updatedAt with different content keeps stored and logs incoming as discarded (Rule 3 + Rule 6)
        mockMvc.perform(put("/v1/expenses/{id}", id)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(expenseJson(id.toString(), "Tie Loser", 2500, "ARS", "comida", "2026-03-12", false, storedUpdatedAt)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.description").value("Initial"))
                .andExpect(jsonPath("$.amountCents").value(2000));
        assertThat(countChangeLogs()).isEqualTo(1);
        Map<String, Object> tieLog = jdbcTemplate.queryForMap("SELECT * FROM expense_change_log ORDER BY id DESC LIMIT 1");
        assertThat(tieLog.get("outcome")).isEqualTo("discarded");
        assertThat(tieLog.get("description")).isEqualTo("Tie Loser");
        assertThat(((Number) tieLog.get("amount")).longValue()).isEqualTo(2500L);

        // 4. Higher updatedAt replaces stored, preserves occurred_at when day unchanged, logs replaced record
        clock.advance(Duration.ofMillis(10));
        long newer = storedUpdatedAt + 10;
        mockMvc.perform(put("/v1/expenses/{id}", id)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(expenseJson(id.toString(), "Updated Same Day", 3000, "ARS", "comida", "2026-03-12", false, newer)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.description").value("Updated Same Day"))
                .andExpect(jsonPath("$.amountCents").value(3000));
        Timestamp afterSameDayUpdate = jdbcTemplate.queryForObject(
                "SELECT occurred_at FROM transaction_entity WHERE external_id = ?", Timestamp.class, id);
        assertThat(afterSameDayUpdate.toInstant()).isEqualTo(initialOccurredAt.toInstant());
        assertThat(countChangeLogs()).isEqualTo(2);
        Map<String, Object> replaceLog = jdbcTemplate.queryForMap("SELECT * FROM expense_change_log ORDER BY id DESC LIMIT 1");
        assertThat(replaceLog.get("outcome")).isEqualTo("replaced");
        assertThat(replaceLog.get("description")).isEqualTo("Initial");

        // 5. Rule 4: deleted=true with LOWER updatedAt wins over deleted=false
        mockMvc.perform(put("/v1/expenses/{id}", id)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(expenseJson(id.toString(), "Deleted", 3000, "ARS", "comida", "2026-03-12", true, 100)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deleted").value(true))
                .andExpect(jsonPath("$.updatedAt").value(100));
        assertThat(countChangeLogs()).isEqualTo(3);

        // 6. Rule 4: deleted=false with HIGHER updatedAt loses to stored deleted=true
        clock.advance(Duration.ofMillis(10));
        mockMvc.perform(put("/v1/expenses/{id}", id)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(expenseJson(id.toString(), "Resurrect attempt", 4000, "ARS", "comida", "2026-03-12", false, clock.millis())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deleted").value(true))
                .andExpect(jsonPath("$.description").value("Deleted"));
        assertThat(countChangeLogs()).isEqualTo(4);
        Map<String, Object> resurrectLog = jdbcTemplate.queryForMap("SELECT * FROM expense_change_log ORDER BY id DESC LIMIT 1");
        assertThat(resurrectLog.get("outcome")).isEqualTo("discarded");
        assertThat(resurrectLog.get("description")).isEqualTo("Resurrect attempt");

        // 7. Deleted record for unknown id is stored as deleted
        UUID unknownDeletedId = UUID.randomUUID();
        mockMvc.perform(put("/v1/expenses/{id}", unknownDeletedId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(expenseJson(unknownDeletedId.toString(), "Tombstone", 500, "ARS", "comida", "2026-03-12", true, 50)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deleted").value(true));
        mockMvc.perform(get("/v1/expenses")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + aliceToken)
                        .param("from", "2026-03-01")
                        .param("to", "2026-03-31"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0));

        // 8. Another owner's id behaves as if it did not exist
        mockMvc.perform(put("/v1/expenses/{id}", id)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + bobToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(expenseJson(id.toString(), "Bob own expense", 7777, "ARS", "comida", "2026-03-12", false, 500)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.description").value("Bob own expense"))
                .andExpect(jsonPath("$.deleted").value(false));

        // Alice's record is still deleted and untouched; Bob has his own active record
        Integer totalWithSameUuid = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM transaction_entity WHERE external_id = ?", Integer.class, id);
        assertThat(totalWithSameUuid).isEqualTo(2);
    }

    @Test
    void shouldSerializeConcurrentWritesForSameOwnerWithoutErrorsOrLostLogs() throws Exception {
        String token = tokenFor(UUID.randomUUID(), "concurrent-writes@example.com");
        // Ensure account is provisioned before concurrent expense writes
        mockMvc.perform(get("/v1/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk());

        UUID sharedExpenseId = UUID.randomUUID();
        int threads = 6;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Integer>> futures = new ArrayList<>();

        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            for (int i = 1; i <= threads; i++) {
                final int idx = i;
                Callable<Integer> task = () -> {
                    ready.countDown();
                    go.await();
                    MvcResult result = mockMvc.perform(put("/v1/expenses/{id}", sharedExpenseId)
                                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(expenseJson(sharedExpenseId.toString(), "Write " + idx, idx * 100L, "ARS", "comida", "2026-03-15", false, idx * 1000L)))
                            .andReturn();
                    return result.getResponse().getStatus();
                };
                futures.add(pool.submit(task));
            }
            ready.await();
            go.countDown();

            for (Future<Integer> f : futures) {
                assertThat(f.get()).isEqualTo(200);
            }
        }

        // Highest updatedAt (threads * 1000L) must have won, and exactly threads - 1 log entries recorded
        Long winningUpdatedAt = jdbcTemplate.queryForObject(
                "SELECT updated_at FROM transaction_entity WHERE external_id = ?", Long.class, sharedExpenseId);
        assertThat(winningUpdatedAt).isEqualTo(threads * 1000L);
        assertThat(countChangeLogs()).isEqualTo(threads - 1);
    }

    @Test
    void shouldIntegrateWebRoutesWithSharedExpensesPerS9() throws Exception {
        UUID sub = UUID.randomUUID();
        String email = "shared-web@example.com";
        String token = tokenFor(sub, email);

        // Provision account via /v1/me then set a known web password
        mockMvc.perform(get("/v1/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk());
        User user = userRepository.findBySub(sub).orElseThrow();
        userRepository.save(new User(user.id(), user.email(), passwordHasher.encode("web-pass"), user.role(), user.weeklyBudgetAmount(), user.sub()));
        MockHttpSession session = loginWeb(email, "web-pass");

        // 1. Create via /v1: one ARS with added custom category, one USD, one deleted ARS
        UUID arsCustomId = UUID.randomUUID();
        UUID usdId = UUID.randomUUID();
        UUID deletedId = UUID.randomUUID();
        String todayDay = LocalDate.now(clock.withZone(BUENOS_AIRES)).toString();

        putExpense(token, arsCustomId, "App ARS custom cat", 5000, "ARS", "my-custom-cat", todayDay, false, 1000);
        putExpense(token, usdId, "App USD", 9000, "USD", "comida", todayDay, false, 1000);
        putExpense(token, deletedId, "App deleted", 7000, "ARS", "comida", todayDay, true, 1000);

        // Web GET /transactions excludes deleted and USD, sees custom category as OTROS
        mockMvc.perform(get("/transactions").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.transactionCount").value(1))
                .andExpect(jsonPath("$.totalAmountCents").value(5000))
                .andExpect(jsonPath("$.items[0].description").value("App ARS custom cat"))
                .andExpect(jsonPath("$.items[0].category").value("OTROS"));

        // Web GET /transactions/OTROS sees it; /transactions/COMIDA sees nothing
        mockMvc.perform(get("/transactions/OTROS").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));
        mockMvc.perform(get("/transactions/COMIDA").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));

        // Web GET /dashboard/spending counts only the non-deleted ARS expense
        mockMvc.perform(get("/dashboard/spending")
                        .session(session)
                        .header("Time-Zone", "America/Argentina/Buenos_Aires"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalAmount").value(50.0))
                .andExpect(jsonPath("$.transactionCount").value(1));

        // Web PUT /transactions/{id} on USD or deleted returns 404
        Long usdNumericId = jdbcTemplate.queryForObject("SELECT id FROM transaction_entity WHERE external_id = ?", Long.class, usdId);
        Long deletedNumericId = jdbcTemplate.queryForObject("SELECT id FROM transaction_entity WHERE external_id = ?", Long.class, deletedId);
        mockMvc.perform(put("/transactions/{id}", usdNumericId)
                        .session(session).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"description":"Try edit USD","amount":100,"category":"COMIDA"}
                                """))
                .andExpect(status().isNotFound());
        mockMvc.perform(put("/transactions/{id}", deletedNumericId)
                        .session(session).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"description":"Try edit deleted","amount":100,"category":"COMIDA"}
                                """))
                .andExpect(status().isNotFound());

        // 2. Web PUT on ARS custom-category expense keeping category=OTROS and omitting occurredAt preserves category_id and day, and raises updated_at
        Long arsNumericId = jdbcTemplate.queryForObject("SELECT id FROM transaction_entity WHERE external_id = ?", Long.class, arsCustomId);
        mockMvc.perform(put("/transactions/{id}", arsNumericId)
                        .session(session).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"description":"Edited from web","amount":5500,"category":"OTROS"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.description").value("Edited from web"));

        Map<String, Object> updatedRow = jdbcTemplate.queryForMap(
                "SELECT category_id, day, updated_at FROM transaction_entity WHERE id = ?", arsNumericId);
        assertThat(updatedRow.get("category_id")).isEqualTo("my-custom-cat");
        assertThat(updatedRow.get("day").toString()).isEqualTo(todayDay);
        assertThat(((Number) updatedRow.get("updated_at")).longValue()).isGreaterThan(1000L);

        // 3. Web POST fills external_id, currency=ARS, category_id, day in Buenos Aires (UTC vs BA diff), updated_at
        mockMvc.perform(post("/transactions")
                        .session(session).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"description":"Late night web","amount":2200,"category":"CUIDADO_PERSONAL","date":"2026-03-15T01:30:00Z"}
                                """))
                .andExpect(status().isCreated());

        Map<String, Object> webCreated = jdbcTemplate.queryForMap(
                "SELECT external_id, currency, category_id, day, deleted, updated_at FROM transaction_entity WHERE description = 'Late night web'");
        assertThat(webCreated.get("external_id")).isNotNull();
        assertThat(webCreated.get("currency")).isEqualTo("ARS");
        assertThat(webCreated.get("category_id")).isEqualTo("cuidado-personal");
        assertThat(webCreated.get("day").toString()).isEqualTo("2026-03-14");
        assertThat(webCreated.get("deleted")).isEqualTo(false);
        assertThat(((Number) webCreated.get("updated_at")).longValue()).isGreaterThan(0L);

        // 4. S9 read sanitization by /v1 for out-of-contract web records
        String long230 = "a".repeat(230);
        jdbcTemplate.update("""
                INSERT INTO transaction_entity (description, amount, category, owner_id, occurred_at, external_id, currency, category_id, day, deleted, updated_at)
                VALUES (NULL, 100, 'COMIDA', ?, NOW(), gen_random_uuid(), 'ARS', 'comida', DATE '2026-04-01', false, 10)
                """, user.id());
        jdbcTemplate.update("""
                INSERT INTO transaction_entity (description, amount, category, owner_id, occurred_at, external_id, currency, category_id, day, deleted, updated_at)
                VALUES ('', 200, 'COMIDA', ?, NOW(), gen_random_uuid(), 'ARS', 'comida', DATE '2026-04-02', false, 10)
                """, user.id());
        jdbcTemplate.update("""
                INSERT INTO transaction_entity (description, amount, category, owner_id, occurred_at, external_id, currency, category_id, day, deleted, updated_at)
                VALUES (?, 300, 'COMIDA', ?, NOW(), gen_random_uuid(), 'ARS', 'comida', DATE '2026-04-03', false, 10)
                """, long230, user.id());
        jdbcTemplate.update("""
                INSERT INTO transaction_entity (description, amount, category, owner_id, occurred_at, external_id, currency, category_id, day, deleted, updated_at)
                VALUES ('Zero amount', 0, 'COMIDA', ?, NOW(), gen_random_uuid(), 'ARS', 'comida', DATE '2026-04-04', false, 10)
                """, user.id());
        jdbcTemplate.update("""
                INSERT INTO transaction_entity (description, amount, category, owner_id, occurred_at, external_id, currency, category_id, day, deleted, updated_at)
                VALUES ('Overflow amount', 99999999901, 'COMIDA', ?, NOW(), gen_random_uuid(), 'ARS', 'comida', DATE '2026-04-05', false, 10)
                """, user.id());

        mockMvc.perform(get("/v1/expenses")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .param("from", "2026-04-01")
                        .param("to", "2026-04-10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(3))
                .andExpect(jsonPath("$.items[0].description").value("a".repeat(200)))
                .andExpect(jsonPath("$.items[1].description").value("Sin descripción"))
                .andExpect(jsonPath("$.items[2].description").value("Sin descripción"));
    }

    @Test
    void shouldKeepClampedRetryIdempotentAfterRealClockPassesOriginalTimeAndClearOnWebEdit() throws Exception {
        UUID sub = UUID.randomUUID();
        String email = "skew-retry@example.com";
        String token = tokenFor(sub, email);
        UUID id = UUID.randomUUID();

        long serverNow = clock.millis();
        long originalFuture = serverNow + 2_000L;
        String body = expenseJson(id.toString(), "Coffee", 100, "ARS", "comida", "2026-03-20", false, originalFuture);

        String first = mockMvc.perform(put("/v1/expenses/{id}", id)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.updatedAt").value(serverNow))
                .andExpect(jsonPath("$.clientUpdatedAt").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        assertThat(countChangeLogs()).isZero();

        // Immediate retry while originalFuture is still ahead of server clock
        String beforePass = mockMvc.perform(put("/v1/expenses/{id}", id)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(beforePass).isEqualTo(first);
        assertThat(countChangeLogs()).isZero();

        // Retry after server clock passes originalFuture
        clock.advance(Duration.ofMillis(2_500));
        String afterPass = mockMvc.perform(put("/v1/expenses/{id}", id)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(afterPass).isEqualTo(first);
        assertThat(countChangeLogs()).isZero();

        // Web edit clears the stored original client updatedAt; subsequent app retry is no longer a repeat
        User user = userRepository.findBySub(sub).orElseThrow();
        userRepository.save(new User(user.id(), user.email(), passwordHasher.encode("web-pass"), user.role(), user.weeklyBudgetAmount(), user.sub()));
        MockHttpSession session = loginWeb(email, "web-pass");
        Long numericId = jdbcTemplate.queryForObject(
                "SELECT id FROM transaction_entity WHERE external_id = ?", Long.class, id);

        mockMvc.perform(put("/transactions/{id}", numericId)
                        .session(session).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"description":"Coffee","amount":100,"category":"COMIDA"}
                                """))
                .andExpect(status().isOk());

        Long clearedClientUpdatedAt = jdbcTemplate.queryForObject(
                "SELECT client_updated_at FROM transaction_entity WHERE id = ?", Long.class, numericId);
        assertThat(clearedClientUpdatedAt).isNull();

        mockMvc.perform(put("/v1/expenses/{id}", id)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());
        assertThat(countChangeLogs()).isEqualTo(1);
        Map<String, Object> lastLog = jdbcTemplate.queryForMap("SELECT outcome, updated_at FROM expense_change_log ORDER BY id DESC LIMIT 1");
        assertThat(lastLog.get("outcome")).isEqualTo("discarded");
        assertThat(((Number) lastLog.get("updated_at")).longValue()).isEqualTo(originalFuture);
    }

    @Test
    void shouldAdvanceRevisionThroughWebAndV1WritesAndPreserveRevisionWhenSavingUser() throws Exception {
        UUID sub = UUID.randomUUID();
        String email = "revision-paths@example.com";
        String token = tokenFor(sub, email);

        // Provision account via /v1/me (seeds default categories, advancing revision)
        mockMvc.perform(get("/v1/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk());

        User user = userRepository.findBySub(sub).orElseThrow();
        Long revAfterProvision = jdbcTemplate.queryForObject(
                "SELECT revision FROM app_user WHERE id = ?", Long.class, user.id());
        assertThat(revAfterProvision).isNotNull().isGreaterThan(0L);

        // Saving user through JPA repository (e.g. setting password) must not reset revision
        userRepository.save(new User(user.id(), user.email(), passwordHasher.encode("web-pass"), user.role(), user.weeklyBudgetAmount(), user.sub()));
        assertThat(jdbcTemplate.queryForObject("SELECT revision FROM app_user WHERE id = ?", Long.class, user.id()))
                .isEqualTo(revAfterProvision);

        MockHttpSession session = loginWeb(email, "web-pass");

        // Updating weekly budget via HTTP (saves user) must not reset revision
        mockMvc.perform(put("/auth/me/weekly-budget")
                        .session(session).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":12500.00}"))
                .andExpect(status().isOk());
        assertThat(jdbcTemplate.queryForObject("SELECT revision FROM app_user WHERE id = ?", Long.class, user.id()))
                .isEqualTo(revAfterProvision);

        // Web POST /transactions moves owner and transaction revision
        mockMvc.perform(post("/transactions")
                        .session(session).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"description":"Web coffee","amount":1800,"category":"COMIDA","date":"2026-03-15T12:00:00Z"}
                                """))
                .andExpect(status().isCreated());

        Long revAfterWebPost = jdbcTemplate.queryForObject(
                "SELECT revision FROM app_user WHERE id = ?", Long.class, user.id());
        Map<String, Object> webTx = jdbcTemplate.queryForMap(
                "SELECT id, revision FROM transaction_entity WHERE owner_id = ? AND description = 'Web coffee'", user.id());
        assertThat(revAfterWebPost).isEqualTo(revAfterProvision + 1);
        assertThat(((Number) webTx.get("revision")).longValue()).isEqualTo(revAfterWebPost);

        // Web PUT /transactions/{id} moves owner and transaction revision
        Long webTxId = ((Number) webTx.get("id")).longValue();
        mockMvc.perform(put("/transactions/{id}", webTxId)
                        .session(session).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"description":"Web coffee edited","amount":2100,"category":"COMIDA"}
                                """))
                .andExpect(status().isOk());

        Long revAfterWebPut = jdbcTemplate.queryForObject(
                "SELECT revision FROM app_user WHERE id = ?", Long.class, user.id());
        Long webTxRevAfterPut = jdbcTemplate.queryForObject(
                "SELECT revision FROM transaction_entity WHERE id = ?", Long.class, webTxId);
        assertThat(revAfterWebPut).isEqualTo(revAfterWebPost + 1);
        assertThat(webTxRevAfterPut).isEqualTo(revAfterWebPut);

        // App PUT /v1/expenses/{id} moves owner and expense revision
        UUID v1ExpenseId = UUID.randomUUID();
        putExpense(token, v1ExpenseId, "App lunch", 3500, "ARS", "comida", "2026-03-15", false, 5000);

        Long revAfterV1Put = jdbcTemplate.queryForObject(
                "SELECT revision FROM app_user WHERE id = ?", Long.class, user.id());
        Long v1ExpenseRev = jdbcTemplate.queryForObject(
                "SELECT revision FROM transaction_entity WHERE owner_id = ? AND external_id = ?",
                Long.class, user.id(), v1ExpenseId);
        assertThat(revAfterV1Put).isEqualTo(revAfterWebPut + 1);
        assertThat(v1ExpenseRev).isEqualTo(revAfterV1Put);

        // Saving user weekly budget again still preserves the advanced revision
        mockMvc.perform(put("/auth/me/weekly-budget")
                        .session(session).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":9999.00}"))
                .andExpect(status().isOk());
        assertThat(jdbcTemplate.queryForObject("SELECT revision FROM app_user WHERE id = ?", Long.class, user.id()))
                .isEqualTo(revAfterV1Put);
    }

    private void putExpense(String token, UUID id, String desc, long amountCents, String currency,
                            String categoryId, String day, boolean deleted, long updatedAt) throws Exception {
        mockMvc.perform(put("/v1/expenses/{id}", id)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(expenseJson(id.toString(), desc, amountCents, currency, categoryId, day, deleted, updatedAt)))
                .andExpect(status().isOk());
    }

    private void assertBadRequest(MockHttpServletRequestBuilder request,
                                  String token,
                                  String expectedField,
                                  String forbiddenValue) throws Exception {
        var actions = mockMvc.perform(request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.title").isNotEmpty())
                .andExpect(jsonPath("$.detail", containsString(expectedField)));
        if (forbiddenValue != null) {
            actions.andExpect(content().string(not(containsString(forbiddenValue))));
        }
    }

    private MockHttpSession loginWeb(String email, String password) throws Exception {
        MvcResult login = mockMvc.perform(post("/auth/login")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"%s"}
                                """.formatted(email, password)))
                .andExpect(status().isOk())
                .andReturn();
        MockHttpSession session = (MockHttpSession) login.getRequest().getSession(false);
        assertThat(session).isNotNull();
        return session;
    }

    private int countChangeLogs() {
        Integer count = jdbcTemplate.queryForObject("SELECT count(*) FROM expense_change_log", Integer.class);
        return count != null ? count : 0;
    }

    private static String expenseJson(String id, String description, long amountCents, String currency,
                                      String categoryId, String day, boolean deleted, long updatedAt) {
        return """
                {"id":"%s","description":"%s","amountCents":%d,"currency":"%s","categoryId":"%s","day":"%s","deleted":%s,"updatedAt":%d}
                """.formatted(id, description, amountCents, currency, categoryId, day, deleted, updatedAt);
    }

    private static String tokenFor(UUID sub, String email) throws Exception {
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .subject(sub.toString())
                .claim("email", email)
                .issuer(supabaseBaseUrl + "/auth/v1")
                .audience("authenticated")
                .issueTime(Date.from(Instant.now().minusSeconds(10)))
                .expirationTime(Date.from(Instant.now().plusSeconds(300)))
                .build();
        SignedJWT jwt = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.ES256).keyID(signingKey.getKeyID()).build(),
                claims
        );
        jwt.sign(new ECDSASigner(signingKey));
        return jwt.serialize();
    }

    @TestConfiguration
    static class MutableClockConfig {
        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock(INITIAL_NOW);
        }
    }

    static final class MutableClock extends Clock {
        private final AtomicReference<Instant> current;

        MutableClock(Instant initial) {
            this.current = new AtomicReference<>(initial);
        }

        void set(Instant instant) {
            current.set(instant);
        }

        void advance(Duration duration) {
            current.updateAndGet(instant -> instant.plus(duration));
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return new Clock() {
                @Override
                public ZoneId getZone() {
                    return zone;
                }

                @Override
                public Clock withZone(ZoneId other) {
                    return MutableClock.this.withZone(other);
                }

                @Override
                public Instant instant() {
                    return current.get();
                }
            };
        }

        @Override
        public Instant instant() {
            return current.get();
        }
    }
}
