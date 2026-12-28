package dio.budgeting.infraestructure.persistence;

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
import dio.budgeting.application.port.out.TransactionRunner;
import dio.budgeting.application.v1.V1RecordSyncService;
import dio.budgeting.domain.Currency;
import dio.budgeting.domain.category.V1Category;
import dio.budgeting.domain.expense.V1Expense;
import dio.budgeting.domain.subscription.PlanInterval;
import dio.budgeting.domain.subscription.SubscriptionPlan;
import dio.budgeting.domain.subscription.V1Subscription;
import dio.budgeting.domain.sync.RecordApplyOutcome;
import dio.budgeting.domain.user.User;
import dio.budgeting.domain.user.UserRepository;
import dio.budgeting.domain.user.UserRole;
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
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

@SpringBootTest(classes = BudgetingApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.ai.openai.api-key=test-key",
        "spring.docker.compose.enabled=false"
})
@Testcontainers
class V1RecordSyncIT {

    private static final JsonMapper JSON_MAPPER = JsonMapper.builder().build();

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
                .keyID("v1-record-sync-key")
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
    private WebApplicationContext webApplicationContext;

    @Autowired
    private V1RecordSyncService recordSyncService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private TransactionRunner transactionRunner;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = webAppContextSetup(webApplicationContext)
                .apply(springSecurity())
                .build();
    }

    @Test
    void shouldInsertReplaceAndDiscardCategoryWithLogAndRevisionSemantics() {
        Long ownerId = createUser().id();

        // 1. First insert: stored, revision assigned, logs nothing
        V1Category v1 = new V1Category("custom-cat", "Café", false, 1000L);
        RecordApplyOutcome insertOutcome = transactionRunner.execute(() -> {
            userRepository.lockById(ownerId);
            return recordSyncService.applyCategory(ownerId, v1);
        });
        assertThat(insertOutcome).isEqualTo(RecordApplyOutcome.APPLIED);

        Map<String, Object> rowAfterInsert = jdbcTemplate.queryForMap(
                "SELECT name, deleted, updated_at, revision FROM public.user_category WHERE owner_id = ? AND id = ?",
                ownerId, "custom-cat"
        );
        assertThat(rowAfterInsert.get("name")).isEqualTo("Café");
        assertThat(rowAfterInsert.get("deleted")).isEqualTo(false);
        assertThat(((Number) rowAfterInsert.get("updated_at")).longValue()).isEqualTo(1000L);
        long revAfterInsert = ((Number) rowAfterInsert.get("revision")).longValue();
        assertThat(revAfterInsert).isGreaterThan(0L);
        assertThat(countRecordLogs(ownerId, "category", "custom-cat")).isEqualTo(0);

        // 2. Replace: stored updated, revision incremented, replaced record logged in JSONB
        V1Category v2 = new V1Category("custom-cat", "Café Especial", false, 2000L);
        RecordApplyOutcome replaceOutcome = transactionRunner.execute(() -> {
            userRepository.lockById(ownerId);
            return recordSyncService.applyCategory(ownerId, v2);
        });
        assertThat(replaceOutcome).isEqualTo(RecordApplyOutcome.APPLIED);

        Map<String, Object> rowAfterReplace = jdbcTemplate.queryForMap(
                "SELECT name, deleted, updated_at, revision FROM public.user_category WHERE owner_id = ? AND id = ?",
                ownerId, "custom-cat"
        );
        assertThat(rowAfterReplace.get("name")).isEqualTo("Café Especial");
        assertThat(((Number) rowAfterReplace.get("updated_at")).longValue()).isEqualTo(2000L);
        long revAfterReplace = ((Number) rowAfterReplace.get("revision")).longValue();
        assertThat(revAfterReplace).isGreaterThan(revAfterInsert);

        List<Map<String, Object>> logsAfterReplace = readRecordLogs(ownerId, "category", "custom-cat");
        assertThat(logsAfterReplace).hasSize(1);
        assertThat(logsAfterReplace.getFirst().get("outcome")).isEqualTo("replaced");
        JsonNode replacedJson = JSON_MAPPER.readTree(logsAfterReplace.getFirst().get("record").toString());
        assertThat(replacedJson.get("id").asString()).isEqualTo("custom-cat");
        assertThat(replacedJson.get("name").asString()).isEqualTo("Café");
        assertThat(replacedJson.get("deleted").booleanValue()).isFalse();
        assertThat(replacedJson.get("updatedAt").longValue()).isEqualTo(1000L);

        // 3. Discard: stored row and revision unchanged, discarded record logged in JSONB
        long userRevBeforeDiscard = readUserRevision(ownerId);
        V1Category stale = new V1Category("custom-cat", "Stale", false, 1500L);
        RecordApplyOutcome discardOutcome = transactionRunner.execute(() -> {
            userRepository.lockById(ownerId);
            return recordSyncService.applyCategory(ownerId, stale);
        });
        assertThat(discardOutcome).isEqualTo(RecordApplyOutcome.DISCARDED);

        Map<String, Object> rowAfterDiscard = jdbcTemplate.queryForMap(
                "SELECT name, deleted, updated_at, revision FROM public.user_category WHERE owner_id = ? AND id = ?",
                ownerId, "custom-cat"
        );
        assertThat(rowAfterDiscard.get("name")).isEqualTo("Café Especial");
        assertThat(((Number) rowAfterDiscard.get("revision")).longValue()).isEqualTo(revAfterReplace);
        assertThat(readUserRevision(ownerId)).isEqualTo(userRevBeforeDiscard);

        List<Map<String, Object>> logsAfterDiscard = readRecordLogs(ownerId, "category", "custom-cat");
        assertThat(logsAfterDiscard).hasSize(2);
        assertThat(logsAfterDiscard.get(1).get("outcome")).isEqualTo("discarded");
        JsonNode discardedJson = JSON_MAPPER.readTree(logsAfterDiscard.get(1).get("record").toString());
        assertThat(discardedJson.get("id").asString()).isEqualTo("custom-cat");
        assertThat(discardedJson.get("name").asString()).isEqualTo("Stale");
        assertThat(discardedJson.get("deleted").booleanValue()).isFalse();
        assertThat(discardedJson.get("updatedAt").longValue()).isEqualTo(1500L);
    }

    @Test
    void shouldInsertReplaceAndDiscardExpenseWithWebMappingLogAndRevisionSemantics() {
        Long ownerId = createUser().id();
        UUID expId = UUID.randomUUID();

        // 1. First insert: stored with web category mapping, occurred_at, client_updated_at; logs nothing
        V1Expense v1 = new V1Expense(
                expId, "Lunch", 250000L, Currency.ARS, "comida", LocalDate.of(2026, 3, 10), false, 1000L
        );
        RecordApplyOutcome insertOutcome = transactionRunner.execute(() -> {
            userRepository.lockById(ownerId);
            return recordSyncService.applyExpense(ownerId, v1);
        });
        assertThat(insertOutcome).isEqualTo(RecordApplyOutcome.APPLIED);

        Map<String, Object> rowAfterInsert = jdbcTemplate.queryForMap(
                """
                SELECT description, amount, category, currency, category_id, day, occurred_at, deleted, updated_at, client_updated_at, revision
                FROM public.transaction_entity
                WHERE owner_id = ? AND external_id = ?
                """,
                ownerId, expId
        );
        assertThat(rowAfterInsert.get("description")).isEqualTo("Lunch");
        assertThat(((Number) rowAfterInsert.get("amount")).longValue()).isEqualTo(250000L);
        assertThat(rowAfterInsert.get("category")).isEqualTo("COMIDA");
        assertThat(rowAfterInsert.get("currency")).isEqualTo("ARS");
        assertThat(rowAfterInsert.get("category_id")).isEqualTo("comida");
        assertThat(rowAfterInsert.get("day").toString()).isEqualTo("2026-03-10");
        assertThat(((Timestamp) rowAfterInsert.get("occurred_at")).toInstant())
                .isEqualTo(LocalDate.of(2026, 3, 10).atTime(LocalTime.NOON).atZone(ZoneId.of("America/Argentina/Buenos_Aires")).toInstant());
        assertThat(rowAfterInsert.get("deleted")).isEqualTo(false);
        assertThat(((Number) rowAfterInsert.get("updated_at")).longValue()).isEqualTo(1000L);
        assertThat(((Number) rowAfterInsert.get("client_updated_at")).longValue()).isEqualTo(1000L);
        long revAfterInsert = ((Number) rowAfterInsert.get("revision")).longValue();
        assertThat(revAfterInsert).isGreaterThan(0L);
        assertThat(countExpenseLogs(ownerId, expId)).isEqualTo(0);

        // 2. Replace with custom category -> web category maps to OTROS, old row logged in expense_change_log
        V1Expense v2 = new V1Expense(
                expId, "Team Lunch", 350000L, Currency.USD, "custom-team", LocalDate.of(2026, 3, 11), false, 2000L
        );
        RecordApplyOutcome replaceOutcome = transactionRunner.execute(() -> {
            userRepository.lockById(ownerId);
            return recordSyncService.applyExpense(ownerId, v2);
        });
        assertThat(replaceOutcome).isEqualTo(RecordApplyOutcome.APPLIED);

        Map<String, Object> rowAfterReplace = jdbcTemplate.queryForMap(
                """
                SELECT description, amount, category, currency, category_id, day, occurred_at, deleted, updated_at, revision
                FROM public.transaction_entity
                WHERE owner_id = ? AND external_id = ?
                """,
                ownerId, expId
        );
        assertThat(rowAfterReplace.get("description")).isEqualTo("Team Lunch");
        assertThat(rowAfterReplace.get("category")).isEqualTo("OTROS");
        assertThat(rowAfterReplace.get("category_id")).isEqualTo("custom-team");
        assertThat(((Timestamp) rowAfterReplace.get("occurred_at")).toInstant())
                .isEqualTo(LocalDate.of(2026, 3, 11).atTime(LocalTime.NOON).atZone(ZoneId.of("America/Argentina/Buenos_Aires")).toInstant());
        long revAfterReplace = ((Number) rowAfterReplace.get("revision")).longValue();
        assertThat(revAfterReplace).isGreaterThan(revAfterInsert);

        List<Map<String, Object>> expLogs = readExpenseLogs(ownerId, expId);
        assertThat(expLogs).hasSize(1);
        assertThat(expLogs.getFirst().get("outcome")).isEqualTo("replaced");
        assertThat(expLogs.getFirst().get("description")).isEqualTo("Lunch");
        assertThat(((Number) expLogs.getFirst().get("amount")).longValue()).isEqualTo(250000L);
        assertThat(expLogs.getFirst().get("category_id")).isEqualTo("comida");

        // 3. Discard: row and revision unchanged, discarded record logged
        long userRevBeforeDiscard = readUserRevision(ownerId);
        V1Expense stale = new V1Expense(
                expId, "Old Lunch", 100L, Currency.ARS, "comida", LocalDate.of(2026, 3, 10), false, 2000L
        );
        RecordApplyOutcome discardOutcome = transactionRunner.execute(() -> {
            userRepository.lockById(ownerId);
            return recordSyncService.applyExpense(ownerId, stale);
        });
        assertThat(discardOutcome).isEqualTo(RecordApplyOutcome.DISCARDED);

        Map<String, Object> rowAfterDiscard = jdbcTemplate.queryForMap(
                "SELECT description, revision FROM public.transaction_entity WHERE owner_id = ? AND external_id = ?",
                ownerId, expId
        );
        assertThat(rowAfterDiscard.get("description")).isEqualTo("Team Lunch");
        assertThat(((Number) rowAfterDiscard.get("revision")).longValue()).isEqualTo(revAfterReplace);
        assertThat(readUserRevision(ownerId)).isEqualTo(userRevBeforeDiscard);

        List<Map<String, Object>> logsAfterDiscard = readExpenseLogs(ownerId, expId);
        assertThat(logsAfterDiscard).hasSize(2);
        assertThat(logsAfterDiscard.get(1).get("outcome")).isEqualTo("discarded");
        assertThat(logsAfterDiscard.get(1).get("description")).isEqualTo("Old Lunch");
        assertThat(((Number) logsAfterDiscard.get(1).get("amount")).longValue()).isEqualTo(100L);
    }

    @Test
    void shouldInsertReplaceDiscardSubscriptionAndReadBackIdenticallyViaGetV1Subscriptions() throws Exception {
        UUID subOwnerSub = UUID.randomUUID();
        String email = "sub-sync-" + UUID.randomUUID() + "@example.com";
        User owner = createUserWithSub(email, subOwnerSub);
        Long ownerId = owner.id();
        UUID subId = UUID.randomUUID();

        SubscriptionPlan plan1 = new SubscriptionPlan(
                LocalDate.of(2026, 1, 1), false, 500000L, Currency.ARS, PlanInterval.MONTH, LocalDate.of(2026, 1, 1), 3, 12
        );
        SubscriptionPlan plan2 = new SubscriptionPlan(
                LocalDate.of(2026, 6, 1), true, 650000L, Currency.USD, PlanInterval.YEAR, LocalDate.of(2026, 6, 15), null, null
        );

        V1Subscription v1 = new V1Subscription(
                subId, "Netflix", "netflix", "Visa", "Shared", List.of(plan1), LocalDate.of(2026, 1, 1), false, false, 1000L
        );

        // 1. Insert
        RecordApplyOutcome insertOutcome = transactionRunner.execute(() -> {
            userRepository.lockById(ownerId);
            return recordSyncService.applySubscription(ownerId, v1);
        });
        assertThat(insertOutcome).isEqualTo(RecordApplyOutcome.APPLIED);
        assertThat(countRecordLogs(ownerId, "subscription", subId.toString())).isEqualTo(0);
        long revAfterInsert = readSubscriptionRevision(ownerId, subId);
        assertThat(revAfterInsert).isGreaterThan(0L);

        // 2. Replace with two plans (both null and non-null freeEvery/instalments, month & year)
        V1Subscription v2 = new V1Subscription(
                subId, "Netflix 4K", "netflix", "Master", "Family", List.of(plan1, plan2), LocalDate.of(2026, 1, 1), true, false, 500L
        );
        RecordApplyOutcome replaceOutcome = transactionRunner.execute(() -> {
            userRepository.lockById(ownerId);
            return recordSyncService.applySubscription(ownerId, v2);
        });
        assertThat(replaceOutcome).isEqualTo(RecordApplyOutcome.APPLIED); // ended=true beats ended=false even with lower updatedAt
        long revAfterReplace = readSubscriptionRevision(ownerId, subId);
        assertThat(revAfterReplace).isGreaterThan(revAfterInsert);

        List<Map<String, Object>> logsAfterReplace = readRecordLogs(ownerId, "subscription", subId.toString());
        assertThat(logsAfterReplace).hasSize(1);
        assertThat(logsAfterReplace.getFirst().get("outcome")).isEqualTo("replaced");
        JsonNode replacedJson = JSON_MAPPER.readTree(logsAfterReplace.getFirst().get("record").toString());
        assertThat(replacedJson.get("name").asString()).isEqualTo("Netflix");
        assertThat(replacedJson.get("plans").size()).isEqualTo(1);
        assertThat(replacedJson.get("plans").get(0).get("every").asString()).isEqualTo("month");
        assertThat(replacedJson.get("plans").get(0).get("freeEvery").intValue()).isEqualTo(3);

        // 3. Discard: ended=false cannot beat ended=true even with higher updatedAt
        long userRevBeforeDiscard = readUserRevision(ownerId);
        V1Subscription stale = new V1Subscription(
                subId, "Reactivated?", "netflix", "Visa", "", List.of(plan1), LocalDate.of(2026, 1, 1), false, false, 9999L
        );
        RecordApplyOutcome discardOutcome = transactionRunner.execute(() -> {
            userRepository.lockById(ownerId);
            return recordSyncService.applySubscription(ownerId, stale);
        });
        assertThat(discardOutcome).isEqualTo(RecordApplyOutcome.DISCARDED);
        assertThat(readSubscriptionRevision(ownerId, subId)).isEqualTo(revAfterReplace);
        assertThat(readUserRevision(ownerId)).isEqualTo(userRevBeforeDiscard);

        List<Map<String, Object>> logsAfterDiscard = readRecordLogs(ownerId, "subscription", subId.toString());
        assertThat(logsAfterDiscard).hasSize(2);
        assertThat(logsAfterDiscard.get(1).get("outcome")).isEqualTo("discarded");
        JsonNode discardedJson = JSON_MAPPER.readTree(logsAfterDiscard.get(1).get("record").toString());
        assertThat(discardedJson.get("name").asString()).isEqualTo("Reactivated?");
        assertThat(discardedJson.get("updatedAt").longValue()).isEqualTo(9999L);

        // 4. Read back via GET /v1/subscriptions and verify exact match with v2
        String token = signToken(subOwnerSub, email);
        String responseBody = mockMvc.perform(get("/v1/subscriptions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8);

        JsonNode root = JSON_MAPPER.readTree(responseBody);
        assertThat(root.get("items").size()).isEqualTo(1);
        JsonNode item = root.get("items").get(0);
        assertThat(item.get("id").asString()).isEqualTo(subId.toString());
        assertThat(item.get("name").asString()).isEqualTo("Netflix 4K");
        assertThat(item.get("service").asString()).isEqualTo("netflix");
        assertThat(item.get("account").asString()).isEqualTo("Master");
        assertThat(item.get("note").asString()).isEqualTo("Family");
        assertThat(item.get("created").asString()).isEqualTo("2026-01-01");
        assertThat(item.get("ended").booleanValue()).isTrue();
        assertThat(item.get("deleted").booleanValue()).isFalse();
        assertThat(item.get("updatedAt").longValue()).isEqualTo(500L);
        assertThat(item.get("plans").size()).isEqualTo(2);
        assertThat(item.get("plans").get(0).get("every").asString()).isEqualTo("month");
        assertThat(item.get("plans").get(0).get("freeEvery").intValue()).isEqualTo(3);
        assertThat(item.get("plans").get(0).get("instalments").intValue()).isEqualTo(12);
        assertThat(item.get("plans").get(1).get("every").asString()).isEqualTo("year");
        assertThat(item.get("plans").get(1).get("paused").booleanValue()).isTrue();
        assertThat(item.get("plans").get(1).get("freeEvery").isNull()).isTrue();
        assertThat(item.get("plans").get(1).get("instalments").isNull()).isTrue();
    }

    @Test
    void shouldIsolateSameRecordIdsAcrossDifferentOwnersAndSeeSequentialEditsInOneTransaction() {
        Long ownerA = createUser().id();
        Long ownerB = createUser().id();
        UUID sharedExpId = UUID.randomUUID();
        UUID sharedSubId = UUID.randomUUID();
        SubscriptionPlan plan = new SubscriptionPlan(
                LocalDate.of(2026, 1, 1), false, 1000L, Currency.ARS, PlanInterval.MONTH, LocalDate.of(2026, 1, 1), null, null
        );

        // Multiple edits to the same records inside ONE transaction for owner A
        transactionRunner.executeVoid(() -> {
            userRepository.lockById(ownerA);
            assertThat(recordSyncService.applyCategory(ownerA, new V1Category("shared-cat", "A1", false, 100L)))
                    .isEqualTo(RecordApplyOutcome.APPLIED);
            assertThat(recordSyncService.applyCategory(ownerA, new V1Category("shared-cat", "A2", false, 200L)))
                    .isEqualTo(RecordApplyOutcome.APPLIED);

            assertThat(recordSyncService.applyExpense(ownerA, new V1Expense(
                    sharedExpId, "Exp A1", 100L, Currency.ARS, "comida", LocalDate.of(2026, 3, 1), false, 100L
            ))).isEqualTo(RecordApplyOutcome.APPLIED);
            assertThat(recordSyncService.applyExpense(ownerA, new V1Expense(
                    sharedExpId, "Exp A2", 200L, Currency.ARS, "comida", LocalDate.of(2026, 3, 1), false, 200L
            ))).isEqualTo(RecordApplyOutcome.APPLIED);

            assertThat(recordSyncService.applySubscription(ownerA, new V1Subscription(
                    sharedSubId, "Sub A1", "", "", "", List.of(plan), LocalDate.of(2026, 1, 1), false, false, 100L
            ))).isEqualTo(RecordApplyOutcome.APPLIED);
            assertThat(recordSyncService.applySubscription(ownerA, new V1Subscription(
                    sharedSubId, "Sub A2", "", "", "", List.of(plan), LocalDate.of(2026, 1, 1), false, false, 200L
            ))).isEqualTo(RecordApplyOutcome.APPLIED);
        });

        // Owner B inserts the EXACT SAME IDs with lower updatedAt -> independent first inserts, no logs!
        transactionRunner.executeVoid(() -> {
            userRepository.lockById(ownerB);
            assertThat(recordSyncService.applyCategory(ownerB, new V1Category("shared-cat", "B1", false, 10L)))
                    .isEqualTo(RecordApplyOutcome.APPLIED);
            assertThat(recordSyncService.applyExpense(ownerB, new V1Expense(
                    sharedExpId, "Exp B1", 50L, Currency.USD, "otros", LocalDate.of(2026, 3, 2), false, 10L
            ))).isEqualTo(RecordApplyOutcome.APPLIED);
            assertThat(recordSyncService.applySubscription(ownerB, new V1Subscription(
                    sharedSubId, "Sub B1", "", "", "", List.of(plan), LocalDate.of(2026, 1, 1), false, false, 10L
            ))).isEqualTo(RecordApplyOutcome.APPLIED);
        });

        // Owner A has final v2 values and 1 replaced log each
        assertThat(jdbcTemplate.queryForObject(
                "SELECT name FROM public.user_category WHERE owner_id = ? AND id = ?", String.class, ownerA, "shared-cat"
        )).isEqualTo("A2");
        assertThat(countRecordLogs(ownerA, "category", "shared-cat")).isEqualTo(1);
        assertThat(countExpenseLogs(ownerA, sharedExpId)).isEqualTo(1);
        assertThat(countRecordLogs(ownerA, "subscription", sharedSubId.toString())).isEqualTo(1);

        // Owner B has its own B1 values and 0 logs
        assertThat(jdbcTemplate.queryForObject(
                "SELECT name FROM public.user_category WHERE owner_id = ? AND id = ?", String.class, ownerB, "shared-cat"
        )).isEqualTo("B1");
        assertThat(countRecordLogs(ownerB, "category", "shared-cat")).isEqualTo(0);
        assertThat(countExpenseLogs(ownerB, sharedExpId)).isEqualTo(0);
        assertThat(countRecordLogs(ownerB, "subscription", sharedSubId.toString())).isEqualTo(0);
    }

    private User createUser() {
        return userRepository.save(new User(
                null,
                "sync-" + UUID.randomUUID() + "@example.com",
                "encoded",
                UserRole.USER,
                null,
                UUID.randomUUID()
        ));
    }

    private User createUserWithSub(String email, UUID sub) {
        return userRepository.save(new User(null, email, "encoded", UserRole.USER, null, sub));
    }

    private long readUserRevision(Long ownerId) {
        return jdbcTemplate.queryForObject("SELECT revision FROM public.app_user WHERE id = ?", Long.class, ownerId);
    }

    private long readSubscriptionRevision(Long ownerId, UUID subId) {
        return jdbcTemplate.queryForObject(
                "SELECT revision FROM public.user_subscription WHERE owner_id = ? AND id = ?",
                Long.class, ownerId, subId
        );
    }

    private int countRecordLogs(Long ownerId, String kind, String recordId) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM public.record_change_log WHERE owner_id = ? AND kind = ? AND record_id = ?",
                Integer.class, ownerId, kind, recordId
        );
    }

    private List<Map<String, Object>> readRecordLogs(Long ownerId, String kind, String recordId) {
        return jdbcTemplate.queryForList(
                "SELECT outcome, record::text AS record FROM public.record_change_log WHERE owner_id = ? AND kind = ? AND record_id = ? ORDER BY id",
                ownerId, kind, recordId
        );
    }

    private int countExpenseLogs(Long ownerId, UUID expenseId) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM public.expense_change_log WHERE owner_id = ? AND expense_id = ?",
                Integer.class, ownerId, expenseId
        );
    }

    private List<Map<String, Object>> readExpenseLogs(Long ownerId, UUID expenseId) {
        return jdbcTemplate.queryForList(
                "SELECT outcome, description, amount, category_id FROM public.expense_change_log WHERE owner_id = ? AND expense_id = ? ORDER BY id",
                ownerId, expenseId
        );
    }

    private String signToken(UUID sub, String email) throws Exception {
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .subject(sub.toString())
                .issuer(supabaseBaseUrl + "/auth/v1")
                .audience("authenticated")
                .claim("email", email)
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
