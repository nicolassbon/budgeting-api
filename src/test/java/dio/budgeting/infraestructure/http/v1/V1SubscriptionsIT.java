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
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Date;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

@SpringBootTest(classes = BudgetingApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.ai.openai.api-key=test-key",
        "spring.docker.compose.enabled=false"
})
@Testcontainers
class V1SubscriptionsIT {

    private static final Path CHARGE_CASES_PATH = Path.of("docs/contract/charge-cases.json");
    private static final JsonMapper JSON_MAPPER = JsonMapper.builder().build();

    private static final UUID LOW_TEXT_UUID = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID HIGH_TEXT_UUID = UUID.fromString("80000000-0000-4000-8000-000000000001");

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
                .keyID("v1-subscriptions-key")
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

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = webAppContextSetup(context)
                .apply(springSecurity())
                .build();
        jdbcTemplate.execute(
                "TRUNCATE TABLE user_subscription, expense_change_log, password_reset_token, user_category, transaction_entity, app_user RESTART IDENTITY CASCADE"
        );
    }

    @Test
    void shouldMatchEveryContractChargeCaseOverHttpWithExactJson() throws Exception {
        JsonNode cases = JSON_MAPPER.readTree(Files.readString(CHARGE_CASES_PATH));
        assertThat(cases.isArray()).isTrue();
        assertThat(cases.size()).isGreaterThan(0);

        for (JsonNode testCase : cases) {
            String caseName = testCase.get("name").asString();
            String from = testCase.get("from").asString();
            String to = testCase.get("to").asString();
            JsonNode sub = testCase.get("subscription");

            UUID ownerSub = UUID.randomUUID();
            String token = tokenFor(ownerSub, ownerSub + "@example.com");
            Long ownerId = provisionAccount(token);

            insertSubscription(
                    ownerId,
                    UUID.fromString(sub.get("id").asString()),
                    sub.get("name").asString(),
                    sub.get("service").asString(),
                    sub.get("account").asString(),
                    sub.get("note").asString(),
                    sub.get("plans").toString(),
                    LocalDate.parse(sub.get("created").asString()),
                    sub.get("ended").booleanValue(),
                    sub.get("deleted").booleanValue(),
                    sub.get("updatedAt").longValue()
            );

            MvcResult result = mockMvc.perform(get("/v1/subscriptions/charges")
                            .param("from", from)
                            .param("to", to)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                    .andExpect(status().isOk())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                    .andReturn();

            ObjectNode expectedRoot = JSON_MAPPER.createObjectNode();
            expectedRoot.set("items", testCase.get("charges"));

            JsonNode actualRoot = JSON_MAPPER.readTree(result.getResponse().getContentAsString());
            assertThat(actualRoot)
                    .as("Contract charge case: %s", caseName)
                    .isEqualTo(expectedRoot);

            for (JsonNode chargeNode : actualRoot.get("items")) {
                assertThat(chargeNode.has("instalmentsLeft"))
                        .as("instalmentsLeft key must always be present in %s", caseName)
                        .isTrue();
            }
        }
    }

    @Test
    void shouldListSubscriptionsOrderedByCreatedThenTextIdWithExactShapeAndEmptyListForNewAccount() throws Exception {
        assertThat(HIGH_TEXT_UUID.compareTo(LOW_TEXT_UUID)).isLessThan(0);

        String emptyToken = tokenFor(UUID.randomUUID(), "empty@example.com");
        mockMvc.perform(get("/v1/subscriptions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + emptyToken))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(content().json("""
                        {"items":[]}
                        """, true));

        String token = tokenFor(UUID.randomUUID(), "list@example.com");
        Long ownerId = provisionAccount(token);

        String twoPlansJson = """
                [
                  {"from":"2026-01-01","paused":false,"amountCents":10000,"currency":"ARS","every":"month","start":"2026-01-10","freeEvery":null,"instalments":null},
                  {"from":"2026-02-01","paused":true,"amountCents":12000,"currency":"USD","every":"year","start":"2026-02-15","freeEvery":3,"instalments":12}
                ]
                """;
        String singlePlanJson = """
                [{"from":"2026-02-01","paused":false,"amountCents":5000,"currency":"ARS","every":"month","start":"2026-02-05","freeEvery":null,"instalments":null}]
                """;

        insertSubscription(ownerId, HIGH_TEXT_UUID, "High ID", "netflix", "Visa", "note-h", singlePlanJson, LocalDate.of(2026, 2, 1), false, false, 200L);
        insertSubscription(ownerId, LOW_TEXT_UUID, "Low ID Ended", "", "Master", "", twoPlansJson, LocalDate.of(2026, 2, 1), true, false, 100L);
        UUID earlierId = UUID.fromString("ffffffff-0000-4000-8000-000000000001");
        insertSubscription(ownerId, earlierId, "Earlier", "spotify", "", "first", singlePlanJson, LocalDate.of(2026, 1, 1), false, false, 50L);
        insertSubscription(ownerId, UUID.fromString("00000000-0000-4000-8000-000000000099"), "Deleted", "", "", "", singlePlanJson, LocalDate.of(2025, 1, 1), false, true, 300L);

        MvcResult result = mockMvc.perform(get("/v1/subscriptions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andReturn();

        JsonNode root = JSON_MAPPER.readTree(result.getResponse().getContentAsString());
        JsonNode items = root.get("items");
        assertThat(items).hasSize(3);
        assertThat(items.get(0).get("id").asString()).isEqualTo(earlierId.toString());
        assertThat(items.get(1).get("id").asString()).isEqualTo(LOW_TEXT_UUID.toString());
        assertThat(items.get(2).get("id").asString()).isEqualTo(HIGH_TEXT_UUID.toString());

        JsonNode endedItem = items.get(1);
        JsonNode expectedEndedItem = JSON_MAPPER.readTree("""
                {
                  "id": "%s",
                  "name": "Low ID Ended",
                  "service": "",
                  "account": "Master",
                  "note": "",
                  "plans": [
                    {
                      "from": "2026-01-01",
                      "paused": false,
                      "amountCents": 10000,
                      "currency": "ARS",
                      "every": "month",
                      "start": "2026-01-10",
                      "freeEvery": null,
                      "instalments": null
                    },
                    {
                      "from": "2026-02-01",
                      "paused": true,
                      "amountCents": 12000,
                      "currency": "USD",
                      "every": "year",
                      "start": "2026-02-15",
                      "freeEvery": 3,
                      "instalments": 12
                    }
                  ],
                  "created": "2026-02-01",
                  "ended": true,
                  "deleted": false,
                  "updatedAt": 100
                }
                """.formatted(LOW_TEXT_UUID));
        assertThat(endedItem).isEqualTo(expectedEndedItem);
        assertThat(endedItem.get("plans").get(0).has("freeEvery")).isTrue();
        assertThat(endedItem.get("plans").get(0).has("instalments")).isTrue();
    }

    @Test
    void shouldOrderChargesByDayThenSubscriptionIdAsLowercaseTextAndExcludeDeleted() throws Exception {
        assertThat(HIGH_TEXT_UUID.compareTo(LOW_TEXT_UUID)).isLessThan(0);

        String token = tokenFor(UUID.randomUUID(), "order@example.com");
        Long ownerId = provisionAccount(token);

        String planJson = """
                [{"from":"2026-01-01","paused":false,"amountCents":1000,"currency":"ARS","every":"month","start":"2026-01-10","freeEvery":null,"instalments":null}]
                """;
        insertSubscription(ownerId, HIGH_TEXT_UUID, "High", "", "", "", planJson, LocalDate.of(2026, 1, 1), false, false, 1L);
        insertSubscription(ownerId, LOW_TEXT_UUID, "Low", "", "", "", planJson, LocalDate.of(2026, 1, 1), false, false, 1L);
        insertSubscription(ownerId, UUID.fromString("00000000-0000-4000-8000-000000000002"), "Deleted", "", "", "", planJson, LocalDate.of(2026, 1, 1), false, true, 1L);

        mockMvc.perform(get("/v1/subscriptions/charges")
                        .param("from", "2026-01-01")
                        .param("to", "2026-02-28")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(4))
                .andExpect(jsonPath("$.items[0].day").value("2026-01-10"))
                .andExpect(jsonPath("$.items[0].subscriptionId").value(LOW_TEXT_UUID.toString()))
                .andExpect(jsonPath("$.items[1].day").value("2026-01-10"))
                .andExpect(jsonPath("$.items[1].subscriptionId").value(HIGH_TEXT_UUID.toString()))
                .andExpect(jsonPath("$.items[2].day").value("2026-02-10"))
                .andExpect(jsonPath("$.items[2].subscriptionId").value(LOW_TEXT_UUID.toString()))
                .andExpect(jsonPath("$.items[3].day").value("2026-02-10"))
                .andExpect(jsonPath("$.items[3].subscriptionId").value(HIGH_TEXT_UUID.toString()));
    }

    @Test
    void shouldValidateChargeRangeAndParametersWithProblemJson() throws Exception {
        String token = tokenFor(UUID.randomUUID(), "range@example.com");
        Long ownerId = provisionAccount(token);

        LocalDate from = LocalDate.of(2026, 1, 1);
        LocalDate maxTo = from.plusDays(799);

        String startEndPlanJson = """
                [{"from":"%s","paused":false,"amountCents":1000,"currency":"ARS","every":"month","start":"%s","freeEvery":null,"instalments":1}]
                """.formatted(from, from);
        String endDayPlanJson = """
                [{"from":"%s","paused":false,"amountCents":2000,"currency":"ARS","every":"month","start":"%s","freeEvery":null,"instalments":1}]
                """.formatted(maxTo, maxTo);
        insertSubscription(ownerId, LOW_TEXT_UUID, "Start Boundary", "", "", "", startEndPlanJson, from, false, false, 1L);
        insertSubscription(ownerId, HIGH_TEXT_UUID, "End Boundary", "", "", "", endDayPlanJson, from, false, false, 2L);

        // 800 days inclusive (from + 799) -> accepted, both end days included
        mockMvc.perform(get("/v1/subscriptions/charges")
                        .param("from", from.toString())
                        .param("to", maxTo.toString())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].day").value(from.toString()))
                .andExpect(jsonPath("$.items[0].subscriptionId").value(LOW_TEXT_UUID.toString()))
                .andExpect(jsonPath("$.items[1].day").value(maxTo.toString()))
                .andExpect(jsonPath("$.items[1].subscriptionId").value(HIGH_TEXT_UUID.toString()));

        // 801 days inclusive (from + 800) -> 400 problem+json without repeating input values
        String tooFar = from.plusDays(800).toString();
        assertBadRequest(
                get("/v1/subscriptions/charges").param("from", from.toString()).param("to", tooFar),
                token,
                "to",
                tooFar
        );

        // from after to -> empty list
        mockMvc.perform(get("/v1/subscriptions/charges")
                        .param("from", "2026-03-10")
                        .param("to", "2026-03-01")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"items":[]}
                        """, true));

        // Missing, empty, repeated, or invalid from / to -> 400 problem+json naming field and not repeating value
        assertBadRequest(get("/v1/subscriptions/charges").param("to", "2026-03-31"), token, "from", null);
        assertBadRequest(get("/v1/subscriptions/charges").param("from", "2026-03-01"), token, "to", null);
        assertBadRequest(get("/v1/subscriptions/charges").param("from", "").param("to", "2026-03-31"), token, "from", null);
        assertBadRequest(get("/v1/subscriptions/charges").param("from", "2026-03-01").param("to", ""), token, "to", null);
        assertBadRequest(get("/v1/subscriptions/charges").param("from", "2026-03-01", "2026-03-02").param("to", "2026-03-31"), token, "from", "2026-03-01");
        assertBadRequest(get("/v1/subscriptions/charges").param("from", "2026-03-01", "2026-03-02").param("to", "2026-03-31"), token, "from", "2026-03-02");
        assertBadRequest(get("/v1/subscriptions/charges").param("from", "2026-03-01").param("to", "2026-03-30", "2026-03-31"), token, "to", "2026-03-30");
        assertBadRequest(get("/v1/subscriptions/charges").param("from", "2026-03-01").param("to", "2026-03-30", "2026-03-31"), token, "to", "2026-03-31");
        assertBadRequest(get("/v1/subscriptions/charges").param("from", "2026-02-30").param("to", "2026-03-31"), token, "from", "2026-02-30");
        assertBadRequest(get("/v1/subscriptions/charges").param("from", "2026-03-01").param("to", "not-a-day"), token, "to", "not-a-day");
        assertBadRequest(get("/v1/subscriptions/charges").param("from", "0000-01-01").param("to", "2026-03-31"), token, "from", "0000-01-01");
    }

    @Test
    void shouldIsolateOwnersEvenWithSameSubscriptionIdAndRejectMissingTokenWith401() throws Exception {
        String tokenA = tokenFor(UUID.randomUUID(), "owner-a@example.com");
        String tokenB = tokenFor(UUID.randomUUID(), "owner-b@example.com");
        Long ownerA = provisionAccount(tokenA);
        Long ownerB = provisionAccount(tokenB);

        String planA = """
                [{"from":"2026-01-01","paused":false,"amountCents":1000,"currency":"ARS","every":"month","start":"2026-01-10","freeEvery":null,"instalments":null}]
                """;
        String planB = """
                [{"from":"2026-01-01","paused":false,"amountCents":9999,"currency":"USD","every":"month","start":"2026-01-10","freeEvery":null,"instalments":null}]
                """;
        insertSubscription(ownerA, LOW_TEXT_UUID, "Owner A Sub", "", "", "", planA, LocalDate.of(2026, 1, 1), false, false, 1L);
        insertSubscription(ownerB, LOW_TEXT_UUID, "Owner B Sub", "", "", "", planB, LocalDate.of(2026, 1, 1), false, false, 2L);
        insertSubscription(ownerB, HIGH_TEXT_UUID, "Owner B Only", "", "", "", planB, LocalDate.of(2026, 1, 1), false, false, 3L);

        mockMvc.perform(get("/v1/subscriptions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].name").value("Owner A Sub"));

        mockMvc.perform(get("/v1/subscriptions/charges")
                        .param("from", "2026-01-01")
                        .param("to", "2026-01-31")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].name").value("Owner A Sub"))
                .andExpect(jsonPath("$.items[0].amountCents").value(1000));

        mockMvc.perform(get("/v1/subscriptions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].id").value(LOW_TEXT_UUID.toString()))
                .andExpect(jsonPath("$.items[0].name").value("Owner B Sub"))
                .andExpect(jsonPath("$.items[1].id").value(HIGH_TEXT_UUID.toString()))
                .andExpect(jsonPath("$.items[1].name").value("Owner B Only"))
                .andExpect(content().string(not(containsString("Owner A Sub"))));

        mockMvc.perform(get("/v1/subscriptions/charges")
                        .param("from", "2026-01-01")
                        .param("to", "2026-01-31")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].subscriptionId").value(LOW_TEXT_UUID.toString()))
                .andExpect(jsonPath("$.items[0].name").value("Owner B Sub"))
                .andExpect(jsonPath("$.items[0].amountCents").value(9999))
                .andExpect(jsonPath("$.items[0].currency").value("USD"))
                .andExpect(jsonPath("$.items[1].subscriptionId").value(HIGH_TEXT_UUID.toString()))
                .andExpect(jsonPath("$.items[1].name").value("Owner B Only"))
                .andExpect(jsonPath("$.items[1].amountCents").value(9999))
                .andExpect(jsonPath("$.items[1].currency").value("USD"))
                .andExpect(content().string(not(containsString("Owner A Sub"))));

        // No token -> existing 401 problem+json
        mockMvc.perform(get("/v1/subscriptions"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(401));

        mockMvc.perform(get("/v1/subscriptions/charges")
                        .param("from", "2026-01-01")
                        .param("to", "2026-01-31"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(401));
    }

    private Long provisionAccount(String token) throws Exception {
        MvcResult result = mockMvc.perform(get("/v1/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode node = JSON_MAPPER.readTree(result.getResponse().getContentAsString());
        return Long.valueOf(node.get("id").asString());
    }

    private void insertSubscription(Long ownerId,
                                    UUID id,
                                    String name,
                                    String service,
                                    String account,
                                    String note,
                                    String plansJson,
                                    LocalDate created,
                                    boolean ended,
                                    boolean deleted,
                                    long updatedAt) {
        jdbcTemplate.update("""
                INSERT INTO user_subscription (owner_id, id, name, service, account, note, plans, created, ended, deleted, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, CAST(? AS jsonb), ?, ?, ?, ?)
                """,
                ownerId, id, name, service, account, note, plansJson, created, ended, deleted, updatedAt
        );
    }

    private void assertBadRequest(MockHttpServletRequestBuilder request,
                                  String token,
                                  String expectedField,
                                  String forbiddenValue) throws Exception {
        var actions = mockMvc.perform(request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.detail", containsString(expectedField)));
        if (forbiddenValue != null) {
            actions.andExpect(content().string(not(containsString(forbiddenValue))));
        }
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
}
