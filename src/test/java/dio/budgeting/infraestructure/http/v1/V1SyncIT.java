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
import dio.budgeting.domain.TransactionRepository;
import dio.budgeting.domain.user.User;
import dio.budgeting.domain.user.UserRepository;
import dio.budgeting.domain.user.UserRole;
import dio.budgeting.infraestructure.persistence.repository.ExpenseChangeLogEntityRepository;
import dio.budgeting.infraestructure.persistence.repository.RecordChangeLogEntityRepository;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.springframework.ai.audio.transcription.TranscriptionModel;
import org.springframework.ai.audio.tts.TextToSpeechModel;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DelegatingDataSource;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import javax.sql.DataSource;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

@SpringBootTest(classes = BudgetingApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.ai.openai.api-key=test-key",
        "spring.docker.compose.enabled=false"
})
@Import(V1SyncIT.MutableClockConfig.class)
@Testcontainers
class V1SyncIT {

    private static final Instant INITIAL_NOW = Instant.parse("2026-03-15T15:00:00Z");
    private static final JsonMapper JSON_MAPPER = JsonMapper.builder().build();
    private static final int ONE_MIB = 1_048_576;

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
                .keyID("v1-sync-key")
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

    @Autowired
    private JdbcExecutionCounter jdbcExecutionCounter;

    @Autowired
    private TransactionRepository transactionRepository;

    @Autowired
    private ExpenseChangeLogEntityRepository expenseChangeLogEntityRepository;

    @Autowired
    private RecordChangeLogEntityRepository recordChangeLogEntityRepository;

    @LocalServerPort
    private int port;

    private MockMvc mockMvc;
    private HttpClient httpClient;

    @BeforeEach
    void setUp() {
        clock.set(INITIAL_NOW);
        mockMvc = webAppContextSetup(context)
                .apply(springSecurity())
                .build();
        httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
        jdbcTemplate.execute(
                "TRUNCATE TABLE sync_change, expense_change_log, record_change_log, password_reset_token, user_category, user_subscription, transaction_entity, app_user RESTART IDENTITY CASCADE"
        );
    }

    // --- Rule 1: First sync (18 categories), paging over 500, exact 500 & 501, web/PUT writes, deleted records, non-contract web expenses ---

    @Test
    void rule1_firstSyncWithCursorZeroBrings18CategoriesAndPagesOver500AcrossAllKindsAndIncludesWebAndPutWrites() throws Exception {
        UUID sub = UUID.randomUUID();
        String email = "rule1-" + sub + "@example.com";
        String token = tokenFor(sub, email);

        // First sync with cursor 0 provisions account and returns the 18 default categories
        JsonNode first = postSyncOk(token, 0, List.of());
        assertThat(first.get("hasMore").booleanValue()).isFalse();
        assertThat(first.get("results").size()).isZero();
        assertThat(first.get("expenses").size()).isZero();
        assertThat(first.get("subscriptions").size()).isZero();
        assertThat(first.get("categories").size()).isEqualTo(18);
        for (JsonNode cat : first.get("categories")) {
            assertThat(cat.get("updatedAt").longValue()).isZero();
            assertThat(cat.get("deleted").booleanValue()).isFalse();
        }
        long cursorAfterInit = first.get("cursor").longValue();
        assertThat(cursorAfterInit).isEqualTo(18L);

        // Give the user a web password so we can test web POST & PUT /transactions
        Long ownerId = findUserIdBySub(sub);
        jdbcTemplate.update("UPDATE app_user SET password = ? WHERE id = ?", passwordHasher.encode("secret123"), ownerId);
        MockHttpSession webSession = loginWeb(email, "secret123");

        // Web POST /transactions
        mockMvc.perform(post("/transactions")
                        .session(webSession).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"description":"Web coffee","amount":1800,"category":"COMIDA","date":"2026-03-15T12:00:00Z"}
                                """))
                .andExpect(status().isCreated());
        Long webTxId = jdbcTemplate.queryForObject(
                "SELECT id FROM transaction_entity WHERE owner_id = ? AND description = 'Web coffee'",
                Long.class, ownerId
        );

        // Web PUT /transactions/{id}
        mockMvc.perform(put("/transactions/{id}", webTxId)
                        .session(webSession).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"description":"Web coffee edited","amount":2100,"category":"COMIDA"}
                                """))
                .andExpect(status().isOk());

        // PUT /v1/expenses/{id}
        UUID putExpId = UUID.randomUUID();
        mockMvc.perform(put("/v1/expenses/{id}", putExpId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(expenseJson(putExpId, "Put lunch", 3500, "ARS", "comida", "2026-03-15", false, 5000)))
                .andExpect(status().isOk());

        // Non-contract web expense (amount <= 0) must be left out while cursor passes it
        UUID invalidWebExpId = UUID.randomUUID();
        jdbcTemplate.update(
                """
                INSERT INTO transaction_entity (description, amount, category, owner_id, occurred_at, external_id, currency, category_id, day, deleted, updated_at)
                VALUES ('Zero web', 0, 'OTROS', ?, TIMESTAMP WITH TIME ZONE '2026-03-15 15:00:00+00', ?, 'ARS', 'otros', DATE '2026-03-15', false, 6000)
                """,
                ownerId, invalidWebExpId
        );

        JsonNode afterWrites = postSyncOk(token, cursorAfterInit, List.of());
        assertThat(afterWrites.get("hasMore").booleanValue()).isFalse();
        long ownerRevNow = readOwnerRevision(ownerId);
        assertThat(afterWrites.get("cursor").longValue()).isEqualTo(ownerRevNow);
        assertThat(afterWrites.get("expenses").size()).isEqualTo(2);
        List<String> descs = new ArrayList<>();
        for (JsonNode exp : afterWrites.get("expenses")) {
            descs.add(exp.get("description").asString());
            assertThat(exp.get("id").asString()).isNotEqualTo(invalidWebExpId.toString());
        }
        assertThat(descs).containsExactlyInAnyOrder("Web coffee edited", "Put lunch");

        // Now test exact 500, 501, and >500 paging across all 3 kinds (including deleted records)
        long pageStartCursor = afterWrites.get("cursor").longValue();
        Set<String> expectedKeys = new HashSet<>();

        // Insert 150 categories, 200 expenses (some deleted), 150 subscriptions = EXACTLY 500 records
        List<ObjectNode> batch1 = new ArrayList<>();
        for (int i = 0; i < 150; i++) {
            String catId = "cat-" + i;
            expectedKeys.add("category:" + catId);
            batch1.add(changeNode(UUID.randomUUID(), "category", categoryNode(catId, "Cat " + i, i % 10 == 0, 10_000 + i)));
        }
        for (int i = 0; i < 200; i++) {
            UUID expId = UUID.randomUUID();
            expectedKeys.add("expense:" + expId);
            batch1.add(changeNode(UUID.randomUUID(), "expense", expenseNode(expId, "Exp " + i, 100 + i, "ARS", "comida", "2026-03-15", i % 7 == 0, 10_000 + i)));
        }
        for (int i = 0; i < 150; i++) {
            UUID subId = UUID.randomUUID();
            expectedKeys.add("subscription:" + subId);
            batch1.add(changeNode(UUID.randomUUID(), "subscription", subscriptionNode(subId, "Sub " + i, false, i % 11 == 0, 10_000 + i)));
        }
        JsonNode exact500Resp = postSyncOk(token, pageStartCursor, batch1);
        assertThat(exact500Resp.get("hasMore").booleanValue()).isFalse();
        assertThat(countTotalRecords(exact500Resp)).isEqualTo(500);
        assertThat(collectKeys(exact500Resp)).isEqualTo(expectedKeys);

        // Add 1 more record -> 501 records above pageStartCursor
        UUID exp501 = UUID.randomUUID();
        expectedKeys.add("expense:" + exp501);
        postSyncOk(token, exact500Resp.get("cursor").longValue(), List.of(
                changeNode(UUID.randomUUID(), "expense", expenseNode(exp501, "Exp 501", 999, "USD", "otros", "2026-03-16", false, 20_000))
        ));

        // Page from pageStartCursor: page 1 has 500 + hasMore=true, page 2 has 1 + hasMore=false
        JsonNode page1 = postSyncOk(token, pageStartCursor, List.of());
        assertThat(countTotalRecords(page1)).isEqualTo(500);
        assertThat(page1.get("hasMore").booleanValue()).isTrue();
        Set<String> seenKeys = new HashSet<>(collectKeys(page1));
        assertThat(seenKeys).hasSize(500);

        JsonNode page2 = postSyncOk(token, page1.get("cursor").longValue(), List.of());
        assertThat(countTotalRecords(page2)).isEqualTo(1);
        assertThat(page2.get("hasMore").booleanValue()).isFalse();
        Set<String> page2Keys = collectKeys(page2);
        assertThat(seenKeys).doesNotContainAnyElementsOf(page2Keys);
        seenKeys.addAll(page2Keys);
        assertThat(seenKeys).isEqualTo(expectedKeys);
        assertThat(page2.get("cursor").longValue()).isEqualTo(readOwnerRevision(ownerId));
    }

    // --- Rule 2: Retries (applied, discarded, rejected; inside one batch; different record; lost response; no state mutation) ---

    @Test
    void rule2_retriesOfAppliedDiscardedAndRejectedReturnFirstResultWithoutMutatingState() throws Exception {
        UUID sub = UUID.randomUUID();
        String token = tokenFor(sub, "rule2-" + sub + "@example.com");
        long cursor0 = postSyncOk(token, 0, List.of()).get("cursor").longValue();
        Long ownerId = findUserIdBySub(sub);

        // Seed an expense so we can trigger a discarded change
        UUID expId = UUID.randomUUID();
        UUID seedChangeId = UUID.randomUUID();
        JsonNode seedResp = postSyncOk(token, cursor0, List.of(
                changeNode(seedChangeId, "expense", expenseNode(expId, "Winner", 5000, "ARS", "comida", "2026-03-15", false, 2000))
        ));
        long cursorAfterSeed = seedResp.get("cursor").longValue();

        // Send a batch with: applied, discarded, rejected, AND a duplicate of the applied changeId inside the SAME batch (with a different record!)
        UUID appliedChangeId = UUID.randomUUID();
        UUID discardedChangeId = UUID.randomUUID();
        UUID rejectedChangeId = UUID.randomUUID();
        String catId = "retry-cat";

        List<ObjectNode> batch = List.of(
                changeNode(appliedChangeId, "category", categoryNode(catId, "Original Name", false, 3000)),
                changeNode(discardedChangeId, "expense", expenseNode(expId, "Stale Loser", 100, "ARS", "comida", "2026-03-15", false, 1000)),
                changeNode(rejectedChangeId, "category", categoryNode("BAD_ID", "Bad", false, 3000)),
                // Same appliedChangeId in the same batch with a DIFFERENT record -> must not apply again
                changeNode(appliedChangeId, "category", categoryNode(catId, "Mutated Name", true, 9999))
        );

        JsonNode firstResp = postSyncOk(token, cursorAfterSeed, batch);
        JsonNode results = firstResp.get("results");
        assertThat(results.size()).isEqualTo(4);
        assertResult(results.get(0), appliedChangeId, "applied", null);
        assertResult(results.get(1), discardedChangeId, "discarded", null);
        assertThat(results.get(2).get("changeId").asString()).isEqualTo(rejectedChangeId.toString());
        assertThat(results.get(2).get("status").asString()).isEqualTo("rejected");
        assertThat(results.get(2).get("reason").asString()).contains("id").doesNotContain("BAD_ID");
        assertResult(results.get(3), appliedChangeId, "applied", null);

        // Snapshot DB state after first batch
        long revSnapshot = readOwnerRevision(ownerId);
        int expLogCountSnapshot = jdbcTemplate.queryForObject("SELECT count(*) FROM expense_change_log WHERE owner_id = ?", Integer.class, ownerId);
        int recLogCountSnapshot = jdbcTemplate.queryForObject("SELECT count(*) FROM record_change_log WHERE owner_id = ?", Integer.class, ownerId);
        String catNameSnapshot = jdbcTemplate.queryForObject("SELECT name FROM user_category WHERE owner_id = ? AND id = ?", String.class, ownerId, catId);
        assertThat(catNameSnapshot).isEqualTo("Original Name");

        // Simulate lost response: resend with old cursorAfterSeed and DIFFERENT/even invalid records under the same changeIds
        List<ObjectNode> retryBatch = List.of(
                changeNode(appliedChangeId, "category", categoryNode(catId, "Should Ignore", true, 99_999)),
                changeNode(discardedChangeId, "expense", expenseNode(expId, "Should Ignore Even Higher", 9999, "ARS", "comida", "2026-03-15", true, 99_999)),
                changeNode(rejectedChangeId, "category", categoryNode("valid-now", "Now Valid", false, 99_999))
        );
        JsonNode retryResp = postSyncOk(token, cursorAfterSeed, retryBatch);
        JsonNode retryResults = retryResp.get("results");
        assertThat(retryResults.size()).isEqualTo(3);
        assertResult(retryResults.get(0), appliedChangeId, "applied", null);
        assertResult(retryResults.get(1), discardedChangeId, "discarded", null);
        assertThat(retryResults.get(2).get("status").asString()).isEqualTo("rejected");
        assertThat(retryResults.get(2).get("reason").asString()).isEqualTo(results.get(2).get("reason").asString());

        // Retry of discarded change brings the current stored winner even when below cursor
        assertThat(collectKeys(retryResp)).contains("expense:" + expId);

        // No stored row, log, or revision changed
        assertThat(readOwnerRevision(ownerId)).isEqualTo(revSnapshot);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM expense_change_log WHERE owner_id = ?", Integer.class, ownerId))
                .isEqualTo(expLogCountSnapshot);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM record_change_log WHERE owner_id = ?", Integer.class, ownerId))
                .isEqualTo(recLogCountSnapshot);
        assertThat(jdbcTemplate.queryForObject("SELECT name FROM user_category WHERE owner_id = ? AND id = ?", String.class, ownerId, catId))
                .isEqualTo("Original Name");
    }

    // --- Rules 3, 4, 5, 6: Conflicts, final states, clock clamping, and change logs ---

    @Test
    void rules3_4_5_6_conflictsFinalStatesClockClampingAndLogsWorkThroughSync() throws Exception {
        UUID sub = UUID.randomUUID();
        String token = tokenFor(sub, "rules3456-" + sub + "@example.com");
        long cursor = postSyncOk(token, 0, List.of()).get("cursor").longValue();
        Long ownerId = findUserIdBySub(sub);
        long serverNow = clock.millis();

        UUID subId = UUID.randomUUID();
        UUID expId = UUID.randomUUID();

        // Fast-clock phone sends two edits of the SAME expense in one batch, both ahead of serverNow:
        // second has higher sent updatedAt -> wins over first, and stored updatedAt is clamped to serverNow!
        JsonNode fastClockResp = postSyncOk(token, cursor, List.of(
                changeNode(UUID.randomUUID(), "expense", expenseNode(expId, "Fast 1", 1000, "ARS", "comida", "2026-03-15", false, serverNow + 50_000)),
                changeNode(UUID.randomUUID(), "expense", expenseNode(expId, "Fast 2", 2000, "ARS", "comida", "2026-03-15", false, serverNow + 60_000)),
                changeNode(UUID.randomUUID(), "subscription", subscriptionNode(subId, "Netflix", false, false, 1000))
        ));
        assertResult(fastClockResp.get("results").get(0), null, "applied", null);
        assertResult(fastClockResp.get("results").get(1), null, "applied", null);
        assertResult(fastClockResp.get("results").get(2), null, "applied", null);
        assertThat(fastClockResp.get("expenses").get(0).get("description").asString()).isEqualTo("Fast 2");
        assertThat(fastClockResp.get("expenses").get(0).get("updatedAt").longValue()).isEqualTo(serverNow);

        // Rule 3 equal updatedAt -> discarded; Rule 4 ended=true beats ended=false; deleted=true beats ended=true
        cursor = fastClockResp.get("cursor").longValue();
        JsonNode conflictResp = postSyncOk(token, cursor, List.of(
                // Equal updatedAt as stored (serverNow) -> discarded (rule 3)
                changeNode(UUID.randomUUID(), "expense", expenseNode(expId, "Tie Loser", 3000, "ARS", "comida", "2026-03-15", false, serverNow)),
                // ended=true with LOWER updatedAt beats ended=false (rule 4)
                changeNode(UUID.randomUUID(), "subscription", subscriptionNode(subId, "Netflix Ended", true, false, 500)),
                // ended=false with HIGHER updatedAt loses to ended=true (rule 4)
                changeNode(UUID.randomUUID(), "subscription", subscriptionNode(subId, "Netflix Revive", false, false, 9000)),
                // deleted=true with LOWER updatedAt beats ended=true (rule 4)
                changeNode(UUID.randomUUID(), "subscription", subscriptionNode(subId, "Netflix Deleted", false, true, 100))
        ));
        assertThat(conflictResp.get("results").get(0).get("status").asString()).isEqualTo("discarded");
        assertThat(conflictResp.get("results").get(1).get("status").asString()).isEqualTo("applied");
        assertThat(conflictResp.get("results").get(2).get("status").asString()).isEqualTo("discarded");
        assertThat(conflictResp.get("results").get(3).get("status").asString()).isEqualTo("applied");

        // Rule 6: logs recorded (expense: 1 replaced + 1 discarded; subscription: 2 replaced + 1 discarded)
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM expense_change_log WHERE owner_id = ? AND expense_id = ?", Integer.class, ownerId, expId
        )).isEqualTo(2);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM record_change_log WHERE owner_id = ? AND kind = 'subscription' AND record_id = ?",
                Integer.class, ownerId, subId.toString()
        )).isEqualTo(3);
    }

    // --- Rule 7: Winners (below cursor, already in page, several discarded with one winner, counted in 500, 500 winners) ---

    @Test
    void rule7_discardedChangeWinnersBelowCursorInPageDeduplicatedAndCountedIn500() throws Exception {
        UUID sub = UUID.randomUUID();
        String token = tokenFor(sub, "rule7-" + sub + "@example.com");
        long cursor0 = postSyncOk(token, 0, List.of()).get("cursor").longValue();

        // Create 500 categories (will all be below cursorAfter500)
        List<ObjectNode> seed500 = new ArrayList<>();
        for (int i = 0; i < 500; i++) {
            seed500.add(changeNode(UUID.randomUUID(), "category", categoryNode("wcat-" + i, "Win " + i, false, 5000)));
        }
        JsonNode seedResp = postSyncOk(token, cursor0, seed500);
        long cursorAfter500 = seedResp.get("cursor").longValue();

        // Add 10 more categories ABOVE cursorAfter500
        List<ObjectNode> above10 = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            above10.add(changeNode(UUID.randomUUID(), "category", categoryNode("above-" + i, "Above " + i, false, 5000)));
        }
        postSyncOk(token, cursorAfter500, above10);

        // 1. Winner below cursor + winner already in page + several discarded changes with the SAME winner
        JsonNode mixedWinnersResp = postSyncOk(token, cursorAfter500, List.of(
                // Two discarded changes targeting the SAME below-cursor winner "wcat-0"
                changeNode(UUID.randomUUID(), "category", categoryNode("wcat-0", "Loser A", false, 1000)),
                changeNode(UUID.randomUUID(), "category", categoryNode("wcat-0", "Loser B", false, 2000)),
                // Discarded change targeting an ABOVE-cursor winner "above-3" (must NOT be repeated!)
                changeNode(UUID.randomUUID(), "category", categoryNode("above-3", "Loser C", false, 1000))
        ));
        assertThat(mixedWinnersResp.get("hasMore").booleanValue()).isFalse();
        // Should contain 10 above-* + 1 wcat-0 = 11 categories, with NO duplicates
        List<String> catIds = new ArrayList<>();
        for (JsonNode cat : mixedWinnersResp.get("categories")) {
            catIds.add(cat.get("id").asString());
        }
        assertThat(catIds).hasSize(11);
        assertThat(new HashSet<>(catIds)).hasSize(11);
        assertThat(catIds).contains("wcat-0", "above-3");

        // 2. Winners counted in the 500: send 500 discarded changes for 500 distinct winners below cursorAfter500
        //    while 10 records exist above cursorAfter500 -> empty page, same cursor, hasMore=true, next request advances!
        List<ObjectNode> fiveHundredDiscards = new ArrayList<>();
        for (int i = 0; i < 500; i++) {
            fiveHundredDiscards.add(changeNode(UUID.randomUUID(), "category", categoryNode("wcat-" + i, "Stale " + i, false, 100)));
        }
        JsonNode fullWinnersResp = postSyncOk(token, cursorAfter500, fiveHundredDiscards);
        assertThat(countTotalRecords(fullWinnersResp)).isEqualTo(500);
        assertThat(fullWinnersResp.get("cursor").longValue()).isEqualTo(cursorAfter500);
        assertThat(fullWinnersResp.get("hasMore").booleanValue()).isTrue();
        for (JsonNode cat : fullWinnersResp.get("categories")) {
            assertThat(cat.get("id").asString()).startsWith("wcat-");
        }

        // Next request with the same cursor and no changes advances and brings the 10 above-* categories
        JsonNode nextResp = postSyncOk(token, fullWinnersResp.get("cursor").longValue(), List.of());
        assertThat(nextResp.get("hasMore").booleanValue()).isFalse();
        assertThat(nextResp.get("cursor").longValue()).isGreaterThan(cursorAfter500);
        assertThat(nextResp.get("categories").size()).isEqualTo(10);
    }

    // --- Rule 8: Bad records rejected while batch continues; unpaired surrogates; every 400 case applies nothing ---

    @Test
    void rule8_badRecordsAreRejectedWhileBatchContinuesAnd400AppliesNothing() throws Exception {
        UUID sub = UUID.randomUUID();
        String token = tokenFor(sub, "rule8-" + sub + "@example.com");
        long cursor = postSyncOk(token, 0, List.of()).get("cursor").longValue();
        Long ownerId = findUserIdBySub(sub);

        String secretValue = "SECRET_LEAK_TOKEN_42";
        UUID validBefore = UUID.randomUUID();
        UUID badField = UUID.randomUUID();
        UUID unknownKind = UUID.randomUUID();
        UUID missingRecord = UUID.randomUUID();
        UUID nonObjectRecord = UUID.randomUUID();
        UUID validAfter = UUID.randomUUID();

        ObjectNode unknownKindChange = JSON_MAPPER.createObjectNode();
        unknownKindChange.put("changeId", unknownKind.toString());
        unknownKindChange.put("kind", secretValue);
        unknownKindChange.set("record", categoryNode("c1", "C1", false, 1000));

        ObjectNode missingRecordChange = JSON_MAPPER.createObjectNode();
        missingRecordChange.put("changeId", missingRecord.toString());
        missingRecordChange.put("kind", "category");

        ObjectNode nonObjectRecordChange = JSON_MAPPER.createObjectNode();
        nonObjectRecordChange.put("changeId", nonObjectRecord.toString());
        nonObjectRecordChange.put("kind", "category");
        nonObjectRecordChange.put("record", secretValue);

        JsonNode resp = postSyncOk(token, cursor, List.of(
                changeNode(validBefore, "category", categoryNode("good-1", "Good 1", false, 1000)),
                changeNode(badField, "category", categoryNode(secretValue, "Bad", false, 1000)),
                unknownKindChange,
                missingRecordChange,
                nonObjectRecordChange,
                changeNode(validAfter, "category", categoryNode("good-2", "Good 2", false, 1000))
        ));

        JsonNode results = resp.get("results");
        assertThat(results.size()).isEqualTo(6);
        assertResult(results.get(0), validBefore, "applied", null);
        assertRejectedWithField(results.get(1), badField, "id", secretValue);
        assertRejectedWithField(results.get(2), unknownKind, "kind", secretValue);
        assertRejectedWithField(results.get(3), missingRecord, "record", null);
        assertRejectedWithField(results.get(4), nonObjectRecord, "record", secretValue);
        assertResult(results.get(5), validAfter, "applied", null);

        // Unpaired UTF-16 surrogates in every text field -> rejected with field name, never 500
        cursor = resp.get("cursor").longValue();
        String unpairedJson = """
                {
                  "cursor": %d,
                  "changes": [
                    {"changeId":"%s","kind":"category","record":{"id":"sur-cat","name":"bad\\ud800name","deleted":false,"updatedAt":1000}},
                    {"changeId":"%s","kind":"expense","record":{"id":"%s","description":"bad\\udc00desc","amountCents":100,"currency":"ARS","categoryId":"comida","day":"2026-03-15","deleted":false,"updatedAt":1000}},
                    {"changeId":"%s","kind":"subscription","record":{"id":"%s","name":"bad\\ud800sub","service":"","account":"","note":"","plans":[{"from":"2026-01-01","paused":false,"amountCents":100,"currency":"ARS","every":"month","start":"2026-01-01","freeEvery":null,"instalments":null}],"created":"2026-01-01","ended":false,"deleted":false,"updatedAt":1000}},
                    {"changeId":"%s","kind":"subscription","record":{"id":"%s","name":"Sub","service":"bad\\ud800","account":"","note":"","plans":[{"from":"2026-01-01","paused":false,"amountCents":100,"currency":"ARS","every":"month","start":"2026-01-01","freeEvery":null,"instalments":null}],"created":"2026-01-01","ended":false,"deleted":false,"updatedAt":1000}},
                    {"changeId":"%s","kind":"subscription","record":{"id":"%s","name":"Sub","service":"","account":"bad\\udc00","note":"","plans":[{"from":"2026-01-01","paused":false,"amountCents":100,"currency":"ARS","every":"month","start":"2026-01-01","freeEvery":null,"instalments":null}],"created":"2026-01-01","ended":false,"deleted":false,"updatedAt":1000}},
                    {"changeId":"%s","kind":"subscription","record":{"id":"%s","name":"Sub","service":"","account":"","note":"bad\\ud800note","plans":[{"from":"2026-01-01","paused":false,"amountCents":100,"currency":"ARS","every":"month","start":"2026-01-01","freeEvery":null,"instalments":null}],"created":"2026-01-01","ended":false,"deleted":false,"updatedAt":1000}}
                  ]
                }
                """.formatted(
                cursor,
                UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID()
        );
        JsonNode surrogateResp = postSyncRawOk(token, unpairedJson);
        assertThat(surrogateResp.get("results").get(0).get("status").asString()).isEqualTo("rejected");
        assertThat(surrogateResp.get("results").get(0).get("reason").asString()).contains("name");
        assertThat(surrogateResp.get("results").get(1).get("status").asString()).isEqualTo("rejected");
        assertThat(surrogateResp.get("results").get(1).get("reason").asString()).contains("description");
        assertThat(surrogateResp.get("results").get(2).get("status").asString()).isEqualTo("rejected");
        assertThat(surrogateResp.get("results").get(2).get("reason").asString()).contains("name");
        assertThat(surrogateResp.get("results").get(3).get("status").asString()).isEqualTo("rejected");
        assertThat(surrogateResp.get("results").get(3).get("reason").asString()).contains("service");
        assertThat(surrogateResp.get("results").get(4).get("status").asString()).isEqualTo("rejected");
        assertThat(surrogateResp.get("results").get(4).get("reason").asString()).contains("account");
        assertThat(surrogateResp.get("results").get(5).get("status").asString()).isEqualTo("rejected");
        assertThat(surrogateResp.get("results").get(5).get("reason").asString()).contains("note");

        // Every 400 case of S4 leaves nothing applied
        long revBefore400 = readOwnerRevision(ownerId);
        List<String> badBodies = new ArrayList<>();
        badBodies.add("{not json");
        badBodies.add("[]");
        badBodies.add("{\"changes\":[]}");
        badBodies.add("{\"cursor\":null,\"changes\":[]}");
        badBodies.add("{\"cursor\":\"0\",\"changes\":[]}");
        badBodies.add("{\"cursor\":1.5,\"changes\":[]}");
        badBodies.add("{\"cursor\":-1,\"changes\":[]}");
        badBodies.add("{\"cursor\":0}");
        badBodies.add("{\"cursor\":0,\"changes\":null}");
        badBodies.add("{\"cursor\":0,\"changes\":{}}");
        // Valid first change followed by non-object change -> 400 and NOTHING applied
        badBodies.add("""
                {"cursor":%d,"changes":[{"changeId":"%s","kind":"category","record":{"id":"must-not-apply-1","name":"No","deleted":false,"updatedAt":1000}},"not-an-object"]}
                """.formatted(revBefore400, UUID.randomUUID()));
        // Valid first change followed by missing changeId -> 400 and NOTHING applied
        badBodies.add("""
                {"cursor":%d,"changes":[{"changeId":"%s","kind":"category","record":{"id":"must-not-apply-2","name":"No","deleted":false,"updatedAt":1000}},{"kind":"category","record":{}}]}
                """.formatted(revBefore400, UUID.randomUUID()));
        // Valid first change followed by invalid changeId -> 400 and NOTHING applied
        badBodies.add("""
                {"cursor":%d,"changes":[{"changeId":"%s","kind":"category","record":{"id":"must-not-apply-3","name":"No","deleted":false,"updatedAt":1000}},{"changeId":"%s","kind":"category","record":{}}]}
                """.formatted(revBefore400, UUID.randomUUID(), secretValue));

        // 501 changes -> 400 and NOTHING applied
        ArrayNode changes501 = JSON_MAPPER.createArrayNode();
        for (int i = 0; i < 501; i++) {
            changes501.add(changeNode(UUID.randomUUID(), "category", categoryNode("over-" + i, "Over", false, 1000)));
        }
        ObjectNode over500Body = JSON_MAPPER.createObjectNode();
        over500Body.put("cursor", revBefore400);
        over500Body.set("changes", changes501);
        badBodies.add(JSON_MAPPER.writeValueAsString(over500Body));

        for (String badBody : badBodies) {
            HttpResponse<String> r = postSyncHttp(token, badBody);
            assertThat(r.statusCode()).as("Expected 400 for body: %s", badBody.substring(0, Math.min(120, badBody.length()))).isEqualTo(400);
            assertThat(r.headers().firstValue("content-type").orElse("")).contains("application/problem+json");
            assertThat(r.body()).doesNotContain(secretValue);
        }

        assertThat(readOwnerRevision(ownerId)).isEqualTo(revBefore400);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM user_category WHERE owner_id = ? AND id LIKE 'must-not-apply-%'",
                Integer.class, ownerId
        )).isZero();
    }

    // --- Rule 9: Two simultaneous syncs of one owner, deterministically coordinated via Postgres lock ---

    @Test
    void rule9_concurrentSyncsOfSameOwnerSerializeDeterministicallyAndNeverLoseRecords() throws Exception {
        UUID sub = UUID.randomUUID();
        String token = tokenFor(sub, "rule9-" + sub + "@example.com");
        long initialCursor = postSyncOk(token, 0, List.of()).get("cursor").longValue();
        Long ownerId = findUserIdBySub(sub);

        UUID expA = UUID.randomUUID();
        UUID expB = UUID.randomUUID();
        UUID sharedChangeId = UUID.randomUUID();
        UUID sharedExpId = UUID.randomUUID();

        String body1 = buildSyncBody(initialCursor, List.of(
                changeNode(UUID.randomUUID(), "expense", expenseNode(expA, "From Sync 1", 1000, "ARS", "comida", "2026-03-15", false, 1000)),
                changeNode(sharedChangeId, "expense", expenseNode(sharedExpId, "Shared Race", 2500, "ARS", "comida", "2026-03-15", false, 1000))
        ));
        String body2 = buildSyncBody(initialCursor, List.of(
                changeNode(UUID.randomUUID(), "expense", expenseNode(expB, "From Sync 2", 2000, "ARS", "comida", "2026-03-15", false, 1000)),
                changeNode(sharedChangeId, "expense", expenseNode(sharedExpId, "Shared Race", 2500, "ARS", "comida", "2026-03-15", false, 1000))
        ));

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try (Connection lockHolder = DriverManager.getConnection(
                POSTGRESQL.getJdbcUrl(), POSTGRESQL.getUsername(), POSTGRESQL.getPassword())) {
            lockHolder.setAutoCommit(false);

            int holderPid;
            try (PreparedStatement ps = lockHolder.prepareStatement(
                    "SELECT pg_backend_pid(), id FROM public.app_user WHERE id = ? FOR UPDATE")) {
                ps.setLong(1, ownerId);
                try (ResultSet rs = ps.executeQuery()) {
                    assertThat(rs.next()).isTrue();
                    holderPid = rs.getInt(1);
                }
            }

            Future<HttpResponse<String>> f1 = pool.submit(() -> postSyncHttp(token, body1));
            Future<HttpResponse<String>> f2 = pool.submit(() -> postSyncHttp(token, body2));

            // Wait deterministically until Postgres reports BOTH sync requests blocked on holderPid
            waitUntilBlockedBy(holderPid, 2, Duration.ofSeconds(10));

            // Release the owner lock so both syncs serialize in Postgres
            lockHolder.rollback();

            HttpResponse<String> r1 = f1.get(15, TimeUnit.SECONDS);
            HttpResponse<String> r2 = f2.get(15, TimeUnit.SECONDS);

            assertThat(r1.statusCode()).isEqualTo(200);
            assertThat(r2.statusCode()).isEqualTo(200);

            JsonNode j1 = JSON_MAPPER.readTree(r1.body());
            JsonNode j2 = JSON_MAPPER.readTree(r2.body());

            // Both see applied for all their changes (including the shared changeId!)
            assertThat(j1.get("results").get(0).get("status").asString()).isEqualTo("applied");
            assertThat(j1.get("results").get(1).get("status").asString()).isEqualTo("applied");
            assertThat(j2.get("results").get(0).get("status").asString()).isEqualTo("applied");
            assertThat(j2.get("results").get(1).get("status").asString()).isEqualTo("applied");

            // All 3 expenses are stored with distinct revisions and sharedExpId was applied only once (0 logs!)
            List<Long> revs = jdbcTemplate.queryForList(
                    "SELECT revision FROM transaction_entity WHERE owner_id = ? AND external_id IN (?, ?, ?)",
                    Long.class, ownerId, expA, expB, sharedExpId
            );
            assertThat(revs).hasSize(3);
            assertThat(new HashSet<>(revs)).hasSize(3);
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM expense_change_log WHERE owner_id = ? AND expense_id = ?",
                    Integer.class, ownerId, sharedExpId
            )).isZero();

            // A phone following its own cursor from EITHER response ends up with all 3 records
            for (JsonNode firstResp : List.of(j1, j2)) {
                Set<String> seen = new HashSet<>(collectKeys(firstResp));
                JsonNode followUp = postSyncOk(token, firstResp.get("cursor").longValue(), List.of());
                seen.addAll(collectKeys(followUp));
                assertThat(seen).contains("expense:" + expA, "expense:" + expB, "expense:" + sharedExpId);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    // --- 409 Conflict when cursor > revision; cursor == revision succeeds ---

    @Test
    void cursorAheadReturns409AndAppliesNothing_cursorEqualToRevisionSucceeds() throws Exception {
        UUID sub = UUID.randomUUID();
        String token = tokenFor(sub, "cursor409-" + sub + "@example.com");
        long currentRev = postSyncOk(token, 0, List.of()).get("cursor").longValue();
        Long ownerId = findUserIdBySub(sub);

        // cursor == revision succeeds
        JsonNode equalResp = postSyncOk(token, currentRev, List.of());
        assertThat(equalResp.get("cursor").longValue()).isEqualTo(currentRev);
        assertThat(equalResp.get("hasMore").booleanValue()).isFalse();
        assertThat(countTotalRecords(equalResp)).isZero();

        // cursor > revision with changes in body -> 409 problem+json and applies NONE
        String body = buildSyncBody(currentRev + 1, List.of(
                changeNode(UUID.randomUUID(), "category", categoryNode("should-not-apply", "No", false, 1000))
        ));
        HttpResponse<String> conflictResp = postSyncHttp(token, body);
        assertThat(conflictResp.statusCode()).isEqualTo(409);
        assertThat(conflictResp.headers().firstValue("content-type").orElse("")).contains("application/problem+json");
        JsonNode problem = JSON_MAPPER.readTree(conflictResp.body());
        assertThat(problem.get("status").intValue()).isEqualTo(409);
        assertThat(problem.get("title").asString()).isNotBlank();

        assertThat(readOwnerRevision(ownerId)).isEqualTo(currentRev);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM user_category WHERE owner_id = ? AND id = 'should-not-apply'",
                Integer.class, ownerId
        )).isZero();
    }

    // --- S7: 1,048,576 bytes accepted, 1,048,577 rejected with 413 (Content-Length & chunked), 401 before 413 ---

    @Test
    void bodySizeLimit413WithContentLengthAndChunkedAfter401() throws Exception {
        UUID sub = UUID.randomUUID();
        String token = tokenFor(sub, "size413-" + sub + "@example.com");
        long cursor = postSyncOk(token, 0, List.of()).get("cursor").longValue();

        String base = "{\"cursor\":" + cursor + ",\"changes\":[]}";
        byte[] exact1MiB = padJsonToExactBytes(base, ONE_MIB);
        byte[] over1MiB = padJsonToExactBytes(base, ONE_MIB + 1);
        assertThat(exact1MiB).hasSize(ONE_MIB);
        assertThat(over1MiB).hasSize(ONE_MIB + 1);

        // 1. With Content-Length: exact 1,048,576 accepted; +1 rejected 413 problem+json
        HttpResponse<String> exactCl = postSyncBytesContentLength(token, exact1MiB);
        assertThat(exactCl.statusCode()).isEqualTo(200);

        HttpResponse<String> overCl = postSyncBytesContentLength(token, over1MiB);
        assertThat(overCl.statusCode()).isEqualTo(413);
        assertThat(overCl.headers().firstValue("content-type").orElse("")).contains("application/problem+json");
        assertThat(JSON_MAPPER.readTree(overCl.body()).get("status").intValue()).isEqualTo(413);

        // 2. Chunked (no Content-Length): exact 1,048,576 accepted; +1 rejected 413 problem+json
        RawHttpResult exactChunked = postSyncChunked(token, exact1MiB);
        assertThat(exactChunked.statusCode()).isEqualTo(200);

        RawHttpResult overChunked = postSyncChunked(token, over1MiB);
        assertThat(overChunked.statusCode()).isEqualTo(413);
        assertThat(overChunked.contentType()).contains("application/problem+json");
        assertThat(JSON_MAPPER.readTree(overChunked.body()).get("status").intValue()).isEqualTo(413);

        // 3. No token with oversized body -> 401 (before 413)
        HttpResponse<String> unauthOverCl = postSyncBytesContentLength(null, over1MiB);
        assertThat(unauthOverCl.statusCode()).isEqualTo(401);
        assertThat(unauthOverCl.headers().firstValue("content-type").orElse("")).contains("application/problem+json");

        RawHttpResult unauthOverChunked = postSyncChunked(null, over1MiB);
        assertThat(unauthOverChunked.statusCode()).isEqualTo(401);
        assertThat(unauthOverChunked.contentType()).contains("application/problem+json");
    }

    // --- Owner isolation & atomicity on unexpected mid-batch failure ---

    @Test
    void ownerIsolationAndAtomicityOnUnexpectedMidBatchFailure() throws Exception {
        UUID subA = UUID.randomUUID();
        UUID subB = UUID.randomUUID();
        String tokenA = tokenFor(subA, "ownerA-" + subA + "@example.com");
        String tokenB = tokenFor(subB, "ownerB-" + subB + "@example.com");

        long cursorA = postSyncOk(tokenA, 0, List.of()).get("cursor").longValue();
        long cursorB = postSyncOk(tokenB, 0, List.of()).get("cursor").longValue();
        Long ownerA = findUserIdBySub(subA);

        UUID sharedChangeId = UUID.randomUUID();
        UUID sharedExpId = UUID.randomUUID();

        // Owner A applies sharedChangeId + sharedExpId with high updatedAt
        JsonNode respA = postSyncOk(tokenA, cursorA, List.of(
                changeNode(sharedChangeId, "expense", expenseNode(sharedExpId, "Owner A", 5000, "ARS", "comida", "2026-03-15", false, 9000))
        ));
        assertResult(respA.get("results").get(0), sharedChangeId, "applied", null);

        // Owner B uses the SAME changeId and SAME record id with lower updatedAt -> treated as brand new!
        JsonNode respB = postSyncOk(tokenB, cursorB, List.of(
                changeNode(sharedChangeId, "expense", expenseNode(sharedExpId, "Owner B", 100, "ARS", "comida", "2026-03-15", false, 100))
        ));
        assertResult(respB.get("results").get(0), sharedChangeId, "applied", null);
        assertThat(respB.get("expenses").size()).isEqualTo(1);
        assertThat(respB.get("expenses").get(0).get("description").asString()).isEqualTo("Owner B");

        // Unexpected failure in the middle of a batch rolls back EVERYTHING
        long revBeforeFailure = readOwnerRevision(ownerA);
        UUID firstChangeId = UUID.randomUUID();
        UUID boomChangeId = UUID.randomUUID();
        jdbcTemplate.execute("""
                CREATE OR REPLACE FUNCTION public.test_boom_on_category()
                RETURNS TRIGGER LANGUAGE plpgsql AS $$
                BEGIN
                    IF NEW.id = 'trigger-boom' THEN
                        RAISE EXCEPTION 'simulated mid-batch failure';
                    END IF;
                    RETURN NEW;
                END;
                $$;
                CREATE TRIGGER trg_test_boom_on_category
                    BEFORE INSERT ON public.user_category
                    FOR EACH ROW EXECUTE FUNCTION public.test_boom_on_category();
                """);
        try {
            String failingBatch = buildSyncBody(revBeforeFailure, List.of(
                    changeNode(firstChangeId, "category", categoryNode("before-boom", "Before Boom", false, 1000)),
                    changeNode(boomChangeId, "category", categoryNode("trigger-boom", "Boom", false, 1000))
            ));
            HttpResponse<String> errResp = postSyncHttp(tokenA, failingBatch);
            assertThat(errResp.statusCode()).isEqualTo(500);
            assertThat(errResp.headers().firstValue("content-type").orElse("")).contains("application/problem+json");
        } finally {
            jdbcTemplate.execute("DROP TRIGGER IF EXISTS trg_test_boom_on_category ON public.user_category");
            jdbcTemplate.execute("DROP FUNCTION IF EXISTS public.test_boom_on_category()");
        }

        // Nothing from the failed batch was persisted
        assertThat(readOwnerRevision(ownerA)).isEqualTo(revBeforeFailure);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM user_category WHERE owner_id = ? AND id = 'before-boom'",
                Integer.class, ownerA
        )).isZero();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM sync_change WHERE owner_id = ? AND change_id IN (?, ?)",
                Integer.class, ownerA, firstChangeId, boomChangeId
        )).isZero();
    }

    @Test
    void should_insertNewSyncRowsWithoutMergeSelects() throws Exception {
        UUID sub = UUID.randomUUID();
        String token = tokenFor(sub, "sql-count@example.com");

        JsonNode initial = postSyncOk(token, 0, List.of());
        long cursor = initial.get("cursor").asLong();
        Long ownerId = findUserIdBySub(sub);

        List<UUID> seededExpenseIds = new ArrayList<>(500);
        List<ObjectNode> expenseChanges = new ArrayList<>(500);
        for (int i = 0; i < 500; i++) {
            UUID expenseId = UUID.randomUUID();
            seededExpenseIds.add(expenseId);
            expenseChanges.add(changeNode(
                    UUID.randomUUID(),
                    "expense",
                    expenseNode(expenseId, "Exp " + i, 1000L + i, "ARS", "comida", "2026-03-15", false, 1000L + i)
            ));
        }
        jdbcExecutionCounter.reset();
        JsonNode expenseResp = postSyncOk(token, cursor, expenseChanges);
        long expenseExecutions = jdbcExecutionCounter.count();
        assertThat(expenseResp.get("results").size()).isEqualTo(500);
        assertThat(expenseResp.get("expenses").size()).isEqualTo(500);
        cursor = expenseResp.get("cursor").asLong();

        List<UUID> seededSubscriptionIds = new ArrayList<>(500);
        List<ObjectNode> subscriptionChanges = new ArrayList<>(500);
        for (int i = 0; i < 500; i++) {
            UUID subscriptionId = UUID.randomUUID();
            seededSubscriptionIds.add(subscriptionId);
            subscriptionChanges.add(changeNode(
                    UUID.randomUUID(),
                    "subscription",
                    subscriptionNode(subscriptionId, "Sub " + i, false, false, 2000L + i)
            ));
        }
        jdbcExecutionCounter.reset();
        JsonNode subscriptionResp = postSyncOk(token, cursor, subscriptionChanges);
        long subscriptionExecutions = jdbcExecutionCounter.count();
        assertThat(subscriptionResp.get("results").size()).isEqualTo(500);
        assertThat(subscriptionResp.get("subscriptions").size()).isEqualTo(500);
        cursor = subscriptionResp.get("cursor").asLong();

        assertThat(expenseExecutions)
                .as("500 new expenses should execute in batched JDBC statements (observed %d)", expenseExecutions)
                .isLessThanOrEqualTo(15L);
        assertThat(subscriptionExecutions)
                .as("500 new subscriptions should execute in batched JDBC statements (observed %d)", subscriptionExecutions)
                .isLessThanOrEqualTo(15L);

        // Mixed batch: updates of existing records, new inserts, discards, and intra-batch duplicates for all 3 kinds.
        UUID sameBatchExpId = UUID.randomUUID();
        UUID sameBatchSubId = UUID.randomUUID();
        UUID existingExpToUpdateTwice = seededExpenseIds.get(0);
        UUID existingExpToUpdateThenDiscard = seededExpenseIds.get(1);
        UUID existingSubToUpdateTwice = seededSubscriptionIds.get(0);

        List<ObjectNode> mixedChanges = new ArrayList<>();
        // Bulk updates of 50 existing expenses + 50 existing subscriptions
        for (int i = 2; i < 52; i++) {
            mixedChanges.add(changeNode(
                    UUID.randomUUID(),
                    "expense",
                    expenseNode(seededExpenseIds.get(i), "Exp updated " + i, 2000L + i, "ARS", "comida", "2026-03-16", false, 5000L + i)
            ));
            mixedChanges.add(changeNode(
                    UUID.randomUUID(),
                    "subscription",
                    subscriptionNode(seededSubscriptionIds.get(i), "Sub updated " + i, false, false, 5000L + i)
            ));
        }
        // Intra-batch: insert then update for category, expense, subscription
        mixedChanges.add(changeNode(UUID.randomUUID(), "category", categoryNode("same-batch-cat", "First", false, 3000)));
        mixedChanges.add(changeNode(UUID.randomUUID(), "category", categoryNode("same-batch-cat", "Updated", false, 4000)));
        mixedChanges.add(changeNode(UUID.randomUUID(), "expense", expenseNode(sameBatchExpId, "First Exp", 1500, "ARS", "comida", "2026-03-15", false, 3000)));
        mixedChanges.add(changeNode(UUID.randomUUID(), "expense", expenseNode(sameBatchExpId, "Updated Exp", 1800, "ARS", "comida", "2026-03-15", false, 4000)));
        mixedChanges.add(changeNode(UUID.randomUUID(), "subscription", subscriptionNode(sameBatchSubId, "First Sub", false, false, 3000)));
        mixedChanges.add(changeNode(UUID.randomUUID(), "subscription", subscriptionNode(sameBatchSubId, "Updated Sub", false, false, 4000)));
        // Intra-batch: update existing twice
        mixedChanges.add(changeNode(UUID.randomUUID(), "expense", expenseNode(existingExpToUpdateTwice, "Twice 1", 3000, "ARS", "comida", "2026-03-15", false, 6000)));
        mixedChanges.add(changeNode(UUID.randomUUID(), "expense", expenseNode(existingExpToUpdateTwice, "Twice 2", 3100, "ARS", "comida", "2026-03-15", false, 7000)));
        mixedChanges.add(changeNode(UUID.randomUUID(), "subscription", subscriptionNode(existingSubToUpdateTwice, "Sub Twice 1", false, false, 6000)));
        mixedChanges.add(changeNode(UUID.randomUUID(), "subscription", subscriptionNode(existingSubToUpdateTwice, "Sub Twice 2", false, false, 7000)));
        // Intra-batch: update existing then stale discard on same record
        UUID discardChangeId = UUID.randomUUID();
        mixedChanges.add(changeNode(UUID.randomUUID(), "expense", expenseNode(existingExpToUpdateThenDiscard, "Winner Exp", 4000, "ARS", "comida", "2026-03-15", false, 8000)));
        mixedChanges.add(changeNode(discardChangeId, "expense", expenseNode(existingExpToUpdateThenDiscard, "Stale Exp", 100, "ARS", "comida", "2026-03-15", false, 7500)));

        jdbcExecutionCounter.reset();
        JsonNode mixedResp = postSyncOk(token, cursor, mixedChanges);
        long mixedExecutions = jdbcExecutionCounter.count();

        assertThat(mixedExecutions)
                .as("Mixed batch of 112 changes should execute in batched JDBC statements (observed %d)", mixedExecutions)
                .isLessThanOrEqualTo(25L);

        assertThat(mixedResp.get("results").size()).isEqualTo(mixedChanges.size());
        for (int i = 0; i < mixedChanges.size() - 1; i++) {
            assertThat(mixedResp.get("results").get(i).get("status").asString()).isEqualTo("applied");
        }
        assertResult(mixedResp.get("results").get(mixedChanges.size() - 1), discardChangeId, "discarded", null);

        Map<String, JsonNode> categoriesById = new HashMap<>();
        for (JsonNode c : mixedResp.get("categories")) {
            categoriesById.put(c.get("id").asString(), c);
        }
        Map<UUID, JsonNode> expensesById = new HashMap<>();
        for (JsonNode e : mixedResp.get("expenses")) {
            expensesById.put(UUID.fromString(e.get("id").asString()), e);
        }
        Map<UUID, JsonNode> subscriptionsById = new HashMap<>();
        for (JsonNode s : mixedResp.get("subscriptions")) {
            subscriptionsById.put(UUID.fromString(s.get("id").asString()), s);
        }

        assertThat(categoriesById.get("same-batch-cat").get("name").asString()).isEqualTo("Updated");
        assertThat(expensesById.get(sameBatchExpId).get("description").asString()).isEqualTo("Updated Exp");
        assertThat(subscriptionsById.get(sameBatchSubId).get("name").asString()).isEqualTo("Updated Sub");
        assertThat(expensesById.get(existingExpToUpdateTwice).get("description").asString()).isEqualTo("Twice 2");
        assertThat(subscriptionsById.get(existingSubToUpdateTwice).get("name").asString()).isEqualTo("Sub Twice 2");
        assertThat(expensesById.get(existingExpToUpdateThenDiscard).get("description").asString()).isEqualTo("Winner Exp");

        // Verify change logs captured every replaced and discarded state, including intra-batch overwrites.
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM record_change_log WHERE owner_id = ? AND kind = 'category' AND record_id = 'same-batch-cat' AND outcome = 'replaced'",
                Integer.class, ownerId
        )).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM expense_change_log WHERE owner_id = ? AND expense_id = ? AND outcome = 'replaced'",
                Integer.class, ownerId, sameBatchExpId
        )).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM record_change_log WHERE owner_id = ? AND kind = 'subscription' AND record_id = ? AND outcome = 'replaced'",
                Integer.class, ownerId, sameBatchSubId.toString()
        )).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM expense_change_log WHERE owner_id = ? AND expense_id = ? AND outcome = 'replaced'",
                Integer.class, ownerId, existingExpToUpdateTwice
        )).isEqualTo(2);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM record_change_log WHERE owner_id = ? AND kind = 'subscription' AND record_id = ? AND outcome = 'replaced'",
                Integer.class, ownerId, existingSubToUpdateTwice.toString()
        )).isEqualTo(2);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM expense_change_log WHERE owner_id = ? AND expense_id = ? AND outcome = 'replaced'",
                Integer.class, ownerId, existingExpToUpdateThenDiscard
        )).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM expense_change_log WHERE owner_id = ? AND expense_id = ? AND outcome = 'discarded'",
                Integer.class, ownerId, existingExpToUpdateThenDiscard
        )).isEqualTo(1);
    }

    @Test
    void should_preserveHistoricalAndExtremeDaysAcrossSyncAndHttpEndpoints() throws Exception {
        UUID sub = UUID.randomUUID();
        String token = tokenFor(sub, "old-days@example.com");

        JsonNode initial = postSyncOk(token, 0, List.of());
        long cursor = initial.get("cursor").asLong();
        Long ownerId = findUserIdBySub(sub);

        List<String> days = List.of("0001-01-01", "1000-02-28", "1582-10-10", "1900-01-01", "9999-12-31");
        Map<String, UUID> expenseIdsByDay = new HashMap<>();
        Map<String, UUID> subscriptionIdsByDay = new HashMap<>();
        List<ObjectNode> firstBatch = new ArrayList<>();

        for (String day : days) {
            UUID expId = UUID.randomUUID();
            UUID subId = UUID.randomUUID();
            expenseIdsByDay.put(day, expId);
            subscriptionIdsByDay.put(day, subId);

            firstBatch.add(changeNode(
                    UUID.randomUUID(),
                    "expense",
                    expenseNode(expId, "Expense " + day, 1500, "ARS", "comida", day, false, 1000)
            ));
            firstBatch.add(changeNode(
                    UUID.randomUUID(),
                    "subscription",
                    subscriptionNodeWithCreated(subId, "Sub " + day, day, false, false, 1000)
            ));
        }

        JsonNode firstSync = postSyncOk(token, cursor, firstBatch);
        for (JsonNode result : firstSync.get("results")) {
            assertThat(result.get("status").asString()).isEqualTo("applied");
        }
        cursor = firstSync.get("cursor").asLong();

        Map<UUID, String> syncedExpenseDays = new HashMap<>();
        for (JsonNode e : firstSync.get("expenses")) {
            syncedExpenseDays.put(UUID.fromString(e.get("id").asString()), e.get("day").asString());
        }
        Map<UUID, String> syncedSubscriptionDays = new HashMap<>();
        for (JsonNode s : firstSync.get("subscriptions")) {
            syncedSubscriptionDays.put(UUID.fromString(s.get("id").asString()), s.get("created").asString());
        }

        for (String day : days) {
            UUID expId = expenseIdsByDay.get(day);
            UUID subId = subscriptionIdsByDay.get(day);

            assertThat(syncedExpenseDays.get(expId)).isEqualTo(day);
            assertThat(syncedSubscriptionDays.get(subId)).isEqualTo(day);

            String dbExpenseDay = jdbcTemplate.queryForObject(
                    "SELECT to_char(day, 'YYYY-MM-DD') FROM transaction_entity WHERE owner_id = ? AND external_id = ?",
                    String.class, ownerId, expId
            );
            String dbSubscriptionCreated = jdbcTemplate.queryForObject(
                    "SELECT to_char(created, 'YYYY-MM-DD') FROM user_subscription WHERE owner_id = ? AND id = ?",
                    String.class, ownerId, subId
            );
            assertThat(dbExpenseDay).isEqualTo(day);
            assertThat(dbSubscriptionCreated).isEqualTo(day);

            MvcResult expGet = mockMvc.perform(get("/v1/expenses")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                            .param("from", day)
                            .param("to", day))
                    .andExpect(status().isOk())
                    .andReturn();
            JsonNode expGetJson = JSON_MAPPER.readTree(expGet.getResponse().getContentAsString());
            assertThat(expGetJson.get("items").size()).isEqualTo(1);
            assertThat(expGetJson.get("items").get(0).get("id").asString()).isEqualTo(expId.toString());
            assertThat(expGetJson.get("items").get(0).get("day").asString()).isEqualTo(day);
        }

        MvcResult subsGet = mockMvc.perform(get("/v1/subscriptions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode subsGetJson = JSON_MAPPER.readTree(subsGet.getResponse().getContentAsString());
        Map<UUID, String> getSubscriptionDays = new HashMap<>();
        for (JsonNode s : subsGetJson.get("items")) {
            getSubscriptionDays.put(UUID.fromString(s.get("id").asString()), s.get("created").asString());
        }
        for (String day : days) {
            assertThat(getSubscriptionDays.get(subscriptionIdsByDay.get(day))).isEqualTo(day);
        }

        mockMvc.perform(get("/v1/subscriptions/charges")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .param("from", "2026-03-01")
                        .param("to", "2026-03-31"))
                .andExpect(status().isOk());

        List<ObjectNode> secondBatch = new ArrayList<>();
        for (String day : days) {
            secondBatch.add(changeNode(
                    UUID.randomUUID(),
                    "expense",
                    expenseNode(expenseIdsByDay.get(day), "Edited Expense " + day, 2500, "ARS", "comida", day, false, 2000)
            ));
            secondBatch.add(changeNode(
                    UUID.randomUUID(),
                    "subscription",
                    subscriptionNodeWithCreated(subscriptionIdsByDay.get(day), "Edited Sub " + day, day, false, false, 2000)
            ));
        }

        JsonNode secondSync = postSyncOk(token, cursor, secondBatch);
        for (JsonNode result : secondSync.get("results")) {
            assertThat(result.get("status").asString()).isEqualTo("applied");
        }
        for (JsonNode e : secondSync.get("expenses")) {
            UUID id = UUID.fromString(e.get("id").asString());
            String expectedDay = expenseIdsByDay.entrySet().stream()
                    .filter(entry -> entry.getValue().equals(id))
                    .findFirst().orElseThrow().getKey();
            assertThat(e.get("day").asString()).isEqualTo(expectedDay);
            assertThat(e.get("description").asString()).isEqualTo("Edited Expense " + expectedDay);
        }
        for (JsonNode s : secondSync.get("subscriptions")) {
            UUID id = UUID.fromString(s.get("id").asString());
            String expectedDay = subscriptionIdsByDay.entrySet().stream()
                    .filter(entry -> entry.getValue().equals(id))
                    .findFirst().orElseThrow().getKey();
            assertThat(s.get("created").asString()).isEqualTo(expectedDay);
            assertThat(s.get("name").asString()).isEqualTo("Edited Sub " + expectedDay);
        }
    }

    @Test
    void should_preserveInstantTimestamptzColumnsOnWriteAndRead() throws Exception {
        Instant expectedLogInstant = Instant.parse("2026-03-15T15:16:17.123456Z");
        clock.set(expectedLogInstant);

        UUID sub = UUID.randomUUID();
        String token = tokenFor(sub, "instant-check@example.com");

        JsonNode initial = postSyncOk(token, 0, List.of());
        long cursor = initial.get("cursor").asLong();
        Long ownerId = findUserIdBySub(sub);

        UUID expId = UUID.randomUUID();
        UUID subId = UUID.randomUUID();
        JsonNode first = postSyncOk(token, cursor, List.of(
                changeNode(UUID.randomUUID(), "expense", expenseNode(expId, "First", 1000, "ARS", "comida", "2026-03-15", false, 1000)),
                changeNode(UUID.randomUUID(), "subscription", subscriptionNode(subId, "First Sub", false, false, 1000))
        ));
        cursor = first.get("cursor").asLong();

        postSyncOk(token, cursor, List.of(
                changeNode(UUID.randomUUID(), "expense", expenseNode(expId, "Second", 2000, "ARS", "comida", "2026-03-15", false, 2000)),
                changeNode(UUID.randomUUID(), "subscription", subscriptionNode(subId, "Second Sub", false, false, 2000))
        ));

        Instant expectedOccurredAt = Instant.parse("2026-03-15T15:00:00Z");
        Instant dbOccurredAt = jdbcTemplate.queryForObject(
                "SELECT occurred_at FROM transaction_entity WHERE owner_id = ? AND external_id = ?",
                Instant.class, ownerId, expId
        );
        Instant dbExpenseLoggedAt = jdbcTemplate.queryForObject(
                "SELECT logged_at FROM expense_change_log WHERE owner_id = ? AND expense_id = ?",
                Instant.class, ownerId, expId
        );
        Instant dbRecordLoggedAt = jdbcTemplate.queryForObject(
                "SELECT logged_at FROM record_change_log WHERE owner_id = ? AND record_id = ?",
                Instant.class, ownerId, subId.toString()
        );

        assertThat(dbOccurredAt).isEqualTo(expectedOccurredAt);
        assertThat(dbExpenseLoggedAt).isEqualTo(expectedLogInstant);
        assertThat(dbRecordLoggedAt).isEqualTo(expectedLogInstant);

        // Also verify Hibernate reads back Instant / TIMESTAMPTZ accurately.
        assertThat(transactionRepository.findByOwnerIdAndExternalId(ownerId, expId))
                .isPresent()
                .get()
                .satisfies(tx -> assertThat(tx.getOccurredAt()).isEqualTo(expectedOccurredAt));
        assertThat(expenseChangeLogEntityRepository.findAll())
                .filteredOn(entry -> ownerId.equals(entry.getOwnerId()) && expId.equals(entry.getExpenseId()))
                .singleElement()
                .satisfies(entry -> assertThat(entry.getLoggedAt()).isEqualTo(expectedLogInstant));
        assertThat(recordChangeLogEntityRepository.findAll())
                .filteredOn(entry -> ownerId.equals(entry.getOwnerId()) && subId.toString().equals(entry.getRecordId()))
                .singleElement()
                .satisfies(entry -> assertThat(entry.getLoggedAt()).isEqualTo(expectedLogInstant));
    }

    // --- Helpers ---

    private void waitUntilBlockedBy(int holderPid, int expectedBlockedCount, Duration timeout) throws Exception {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            Integer blocked = jdbcTemplate.queryForObject(
                    """
                    SELECT count(*)
                    FROM pg_stat_activity
                    WHERE pid <> ?
                      AND wait_event_type = 'Lock'
                      AND query ILIKE '%app_user%'
                    """,
                    Integer.class, holderPid
            );
            if (blocked != null && blocked >= expectedBlockedCount) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("Timed out waiting for " + expectedBlockedCount + " queries to block on app_user lock held by pid " + holderPid);
    }

    private JsonNode postSyncOk(String token, long cursor, List<ObjectNode> changes) throws Exception {
        return postSyncRawOk(token, buildSyncBody(cursor, changes));
    }

    private JsonNode postSyncRawOk(String token, String rawJson) throws Exception {
        HttpResponse<String> response = postSyncHttp(token, rawJson);
        assertThat(response.statusCode())
                .as("Expected 200 from POST /v1/sync, got %d: %s", response.statusCode(), response.body())
                .isEqualTo(200);
        return JSON_MAPPER.readTree(response.body());
    }

    private HttpResponse<String> postSyncHttp(String token, String body) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + port + "/v1/sync"))
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        if (token != null) {
            builder.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }
        return httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private HttpResponse<String> postSyncBytesContentLength(String token, byte[] body) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + port + "/v1/sync"))
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body));
        if (token != null) {
            builder.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }
        return httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private RawHttpResult postSyncChunked(String token, byte[] body) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) URI.create("http://127.0.0.1:" + port + "/v1/sync").toURL().openConnection();
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setChunkedStreamingMode(8192);
        conn.setRequestProperty(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE);
        if (token != null) {
            conn.setRequestProperty(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }
        try (OutputStream os = conn.getOutputStream();
             InputStream is = new ByteArrayInputStream(body)) {
            is.transferTo(os);
        } catch (Exception ignored) {
            // Server may close stream early after sending 401/413
        }
        int status = conn.getResponseCode();
        String contentType = conn.getContentType() == null ? "" : conn.getContentType();
        InputStream respStream = status >= 400 ? conn.getErrorStream() : conn.getInputStream();
        String respBody = respStream == null ? "" : new String(respStream.readAllBytes(), StandardCharsets.UTF_8);
        conn.disconnect();
        return new RawHttpResult(status, contentType, respBody);
    }

    private static byte[] padJsonToExactBytes(String compactJson, int targetBytes) {
        byte[] baseBytes = compactJson.getBytes(StandardCharsets.UTF_8);
        int padding = targetBytes - baseBytes.length;
        assertThat(padding).isGreaterThanOrEqualTo(0);
        return (compactJson + " ".repeat(padding)).getBytes(StandardCharsets.UTF_8);
    }

    private static String buildSyncBody(long cursor, List<ObjectNode> changes) {
        ObjectNode root = JSON_MAPPER.createObjectNode();
        root.put("cursor", cursor);
        ArrayNode arr = JSON_MAPPER.createArrayNode();
        for (ObjectNode c : changes) {
            arr.add(c);
        }
        root.set("changes", arr);
        return JSON_MAPPER.writeValueAsString(root);
    }

    private static ObjectNode changeNode(UUID changeId, String kind, ObjectNode record) {
        ObjectNode node = JSON_MAPPER.createObjectNode();
        node.put("changeId", changeId.toString());
        node.put("kind", kind);
        node.set("record", record);
        return node;
    }

    private static ObjectNode categoryNode(String id, String name, boolean deleted, long updatedAt) {
        ObjectNode node = JSON_MAPPER.createObjectNode();
        node.put("id", id);
        node.put("name", name);
        node.put("deleted", deleted);
        node.put("updatedAt", updatedAt);
        return node;
    }

    private static ObjectNode expenseNode(UUID id, String desc, long amountCents, String currency,
                                          String categoryId, String day, boolean deleted, long updatedAt) {
        ObjectNode node = JSON_MAPPER.createObjectNode();
        node.put("id", id.toString());
        node.put("description", desc);
        node.put("amountCents", amountCents);
        node.put("currency", currency);
        node.put("categoryId", categoryId);
        node.put("day", day);
        node.put("deleted", deleted);
        node.put("updatedAt", updatedAt);
        return node;
    }

    private static String expenseJson(UUID id, String desc, long amountCents, String currency,
                                      String categoryId, String day, boolean deleted, long updatedAt) {
        return JSON_MAPPER.writeValueAsString(expenseNode(id, desc, amountCents, currency, categoryId, day, deleted, updatedAt));
    }

    private static ObjectNode subscriptionNode(UUID id, String name, boolean ended, boolean deleted, long updatedAt) {
        ObjectNode plan = JSON_MAPPER.createObjectNode();
        plan.put("from", "2026-01-01");
        plan.put("paused", false);
        plan.put("amountCents", 500000L);
        plan.put("currency", "ARS");
        plan.put("every", "month");
        plan.put("start", "2026-01-01");
        plan.putNull("freeEvery");
        plan.putNull("instalments");

        ArrayNode plans = JSON_MAPPER.createArrayNode();
        plans.add(plan);

        ObjectNode node = JSON_MAPPER.createObjectNode();
        node.put("id", id.toString());
        node.put("name", name);
        node.put("service", "netflix");
        node.put("account", "Visa");
        node.put("note", "");
        node.set("plans", plans);
        node.put("created", "2026-01-01");
        node.put("ended", ended);
        node.put("deleted", deleted);
        node.put("updatedAt", updatedAt);
        return node;
    }

    private static ObjectNode subscriptionNodeWithCreated(UUID id, String name, String created, boolean ended, boolean deleted, long updatedAt) {
        ObjectNode node = subscriptionNode(id, name, ended, deleted, updatedAt);
        node.put("created", created);
        return node;
    }

    private static void assertResult(JsonNode node, UUID expectedChangeId, String expectedStatus, String expectedReason) {
        if (expectedChangeId != null) {
            assertThat(node.get("changeId").asString()).isEqualTo(expectedChangeId.toString());
        }
        assertThat(node.get("status").asString()).isEqualTo(expectedStatus);
        assertThat(node.has("reason")).isTrue();
        if (expectedReason == null) {
            assertThat(node.get("reason").isNull()).isTrue();
        } else {
            assertThat(node.get("reason").asString()).isEqualTo(expectedReason);
        }
    }

    private static void assertRejectedWithField(JsonNode node, UUID expectedChangeId, String expectedField, String forbiddenValue) {
        assertThat(node.get("changeId").asString()).isEqualTo(expectedChangeId.toString());
        assertThat(node.get("status").asString()).isEqualTo("rejected");
        assertThat(node.has("reason")).isTrue();
        String reason = node.get("reason").asString();
        assertThat(reason).contains(expectedField);
        if (forbiddenValue != null) {
            assertThat(reason).doesNotContain(forbiddenValue);
        }
    }

    private static int countTotalRecords(JsonNode syncResp) {
        return syncResp.get("categories").size()
                + syncResp.get("expenses").size()
                + syncResp.get("subscriptions").size();
    }

    private static Set<String> collectKeys(JsonNode syncResp) {
        Set<String> keys = new HashSet<>();
        for (JsonNode c : syncResp.get("categories")) {
            keys.add("category:" + c.get("id").asString());
        }
        for (JsonNode e : syncResp.get("expenses")) {
            keys.add("expense:" + e.get("id").asString());
        }
        for (JsonNode s : syncResp.get("subscriptions")) {
            keys.add("subscription:" + s.get("id").asString());
        }
        return keys;
    }

    private Long findUserIdBySub(UUID sub) {
        return jdbcTemplate.queryForObject("SELECT id FROM app_user WHERE sub = ?", Long.class, sub);
    }

    private long readOwnerRevision(Long ownerId) {
        return jdbcTemplate.queryForObject("SELECT revision FROM app_user WHERE id = ?", Long.class, ownerId);
    }

    private MockHttpSession loginWeb(String email, String password) throws Exception {
        MvcResult login = mockMvc.perform(post("/auth/login")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return (MockHttpSession) login.getRequest().getSession(false);
    }

    private String tokenFor(UUID sub, String email) throws Exception {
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

    private record RawHttpResult(int statusCode, String contentType, String body) {
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class MutableClockConfig {
        @Bean
        @Primary
        MutableClock mutableClock() {
            return new MutableClock(INITIAL_NOW);
        }

        @Bean
        JdbcExecutionCounter jdbcExecutionCounter() {
            return new JdbcExecutionCounter();
        }

        @Bean
        static BeanPostProcessor countingDataSourcePostProcessor(JdbcExecutionCounter counter) {
            return new BeanPostProcessor() {
                @Override
                public Object postProcessAfterInitialization(Object bean, String beanName) throws BeansException {
                    if (bean instanceof DataSource dataSource && !(bean instanceof CountingDataSource)) {
                        return new CountingDataSource(dataSource, counter);
                    }
                    return bean;
                }
            };
        }
    }

    static class JdbcExecutionCounter {
        private final AtomicLong executions = new AtomicLong();

        void reset() {
            executions.set(0);
        }

        void increment() {
            executions.incrementAndGet();
        }

        long count() {
            return executions.get();
        }
    }

    static class CountingDataSource extends DelegatingDataSource implements AutoCloseable {
        private static final Set<String> EXECUTION_METHODS = Set.of(
                "execute",
                "executeQuery",
                "executeUpdate",
                "executeBatch",
                "executeLargeUpdate",
                "executeLargeBatch"
        );

        private final JdbcExecutionCounter counter;

        CountingDataSource(DataSource targetDataSource, JdbcExecutionCounter counter) {
            super(targetDataSource);
            this.counter = counter;
        }

        @Override
        public Connection getConnection() throws SQLException {
            return wrapConnection(super.getConnection());
        }

        @Override
        public Connection getConnection(String username, String password) throws SQLException {
            return wrapConnection(super.getConnection(username, password));
        }

        @Override
        public void close() throws Exception {
            DataSource target = getTargetDataSource();
            if (target instanceof AutoCloseable closeable) {
                closeable.close();
            }
        }

        private Connection wrapConnection(Connection target) {
            return (Connection) Proxy.newProxyInstance(
                    Connection.class.getClassLoader(),
                    new Class<?>[]{Connection.class},
                    (proxy, method, args) -> {
                        try {
                            Object result = method.invoke(target, args);
                            if (result instanceof CallableStatement callableStatement) {
                                return wrapStatement(callableStatement, CallableStatement.class);
                            }
                            if (result instanceof PreparedStatement preparedStatement) {
                                return wrapStatement(preparedStatement, PreparedStatement.class);
                            }
                            if (result instanceof Statement statement) {
                                return wrapStatement(statement, Statement.class);
                            }
                            return result;
                        } catch (InvocationTargetException e) {
                            throw e.getTargetException();
                        }
                    }
            );
        }

        private <T extends Statement> T wrapStatement(T target, Class<T> iface) {
            return iface.cast(Proxy.newProxyInstance(
                    iface.getClassLoader(),
                    new Class<?>[]{iface},
                    (proxy, method, args) -> {
                        if (EXECUTION_METHODS.contains(method.getName())) {
                            counter.increment();
                        }
                        try {
                            return method.invoke(target, args);
                        } catch (InvocationTargetException e) {
                            throw e.getTargetException();
                        }
                    }
            ));
        }
    }

    static class MutableClock extends Clock {
        private final AtomicReference<Instant> current;

        MutableClock(Instant initial) {
            this.current = new AtomicReference<>(initial);
        }

        void set(Instant instant) {
            this.current.set(instant);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current.get();
        }
    }
}
