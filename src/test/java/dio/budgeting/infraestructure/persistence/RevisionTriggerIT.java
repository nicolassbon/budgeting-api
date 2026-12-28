package dio.budgeting.infraestructure.persistence;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.Array;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class RevisionTriggerIT {

    @Container
    private static final PostgreSQLContainer<?> POSTGRESQL = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("budgeting")
            .withUsername("app")
            .withPassword("app");

    @BeforeAll
    static void migrateSchema() {
        Flyway.configure()
                .dataSource(POSTGRESQL.getJdbcUrl(), POSTGRESQL.getUsername(), POSTGRESQL.getPassword())
                .locations("classpath:db/migration")
                .load()
                .migrate();
    }

    @Test
    void should_incrementOwnerRevisionAndOverrideClientValue_onInsertAndUpdateAcrossAllThreeTables() throws SQLException {
        try (Connection conn = openConnection()) {
            long ownerA = insertUser(conn, "trigger-a-" + UUID.randomUUID() + "@example.com");
            long ownerB = insertUser(conn, "trigger-b-" + UUID.randomUUID() + "@example.com");

            assertThat(readUserRevision(conn, ownerA)).isEqualTo(0L);
            assertThat(readUserRevision(conn, ownerB)).isEqualTo(0L);

            // 1. user_category INSERT with bogus client revision -> 1
            long catInsertRev = insertCategory(conn, ownerA, "cat-1", "Food", 999L);
            assertThat(catInsertRev).isEqualTo(1L);
            assertThat(readUserRevision(conn, ownerA)).isEqualTo(1L);
            assertThat(readUserRevision(conn, ownerB)).isEqualTo(0L);

            // 2. user_category UPDATE with bogus client revision -> 2
            long catUpdateRev = updateCategory(conn, ownerA, "cat-1", "Food Updated", 0L);
            assertThat(catUpdateRev).isEqualTo(2L);
            assertThat(readUserRevision(conn, ownerA)).isEqualTo(2L);
            assertThat(readUserRevision(conn, ownerB)).isEqualTo(0L);

            // 3. transaction_entity INSERT with bogus client revision -> 3
            long txId = insertTransaction(conn, ownerA, "Coffee", 500L);
            assertThat(readTransactionRevision(conn, txId)).isEqualTo(3L);
            assertThat(readUserRevision(conn, ownerA)).isEqualTo(3L);
            assertThat(readUserRevision(conn, ownerB)).isEqualTo(0L);

            // 4. transaction_entity UPDATE with bogus client revision -> 4
            long txUpdateRev = updateTransaction(conn, txId, "Coffee Large", -42L);
            assertThat(txUpdateRev).isEqualTo(4L);
            assertThat(readUserRevision(conn, ownerA)).isEqualTo(4L);
            assertThat(readUserRevision(conn, ownerB)).isEqualTo(0L);

            // 5. user_subscription INSERT with bogus client revision -> 5
            UUID subId = UUID.randomUUID();
            long subInsertRev = insertSubscription(conn, ownerA, subId, "Netflix", 12345L);
            assertThat(subInsertRev).isEqualTo(5L);
            assertThat(readUserRevision(conn, ownerA)).isEqualTo(5L);
            assertThat(readUserRevision(conn, ownerB)).isEqualTo(0L);

            // 6. user_subscription UPDATE with bogus client revision -> 6
            long subUpdateRev = updateSubscription(conn, ownerA, subId, "Netflix HD", 1L);
            assertThat(subUpdateRev).isEqualTo(6L);
            assertThat(readUserRevision(conn, ownerA)).isEqualTo(6L);
            assertThat(readUserRevision(conn, ownerB)).isEqualTo(0L);

            // 7. transaction_entity without owner keeps 0 on INSERT and UPDATE, even when client sends non-zero
            long orphanTxId = insertTransaction(conn, null, "Orphan", 777L);
            assertThat(readTransactionRevision(conn, orphanTxId)).isEqualTo(0L);
            long orphanUpdateRev = updateTransaction(conn, orphanTxId, "Orphan Updated", 888L);
            assertThat(orphanUpdateRev).isEqualTo(0L);
            assertThat(readUserRevision(conn, ownerA)).isEqualTo(6L);
            assertThat(readUserRevision(conn, ownerB)).isEqualTo(0L);
        }
    }

    @Test
    void should_serializeConcurrentTransactionsForSameOwnerWithoutBlockingOtherOwners() throws Exception {
        long ownerA;
        long ownerB;
        try (Connection setupConn = openConnection()) {
            ownerA = insertUser(setupConn, "conc-a-" + UUID.randomUUID() + "@example.com");
            ownerB = insertUser(setupConn, "conc-b-" + UUID.randomUUID() + "@example.com");
        }

        try (Connection tx2 = openConnection();
             ExecutorService executor = Executors.newSingleThreadExecutor();
             Connection observer = openConnection();
             Connection tx1 = openConnection()) {
            tx1.setAutoCommit(false);
            tx2.setAutoCommit(false);

            int tx1Pid = readBackendPid(tx1);
            int tx2Pid = readBackendPid(tx2);

            // Tx1 inserts a category for Owner A and holds the lock on app_user(ownerA) uncommitted
            long tx1Rev = insertCategory(tx1, ownerA, "tx1-cat", "From Tx1", 0L);
            assertThat(tx1Rev).isEqualTo(1L);

            // Start Tx2 inserting a category for the same Owner A; it must block on Tx1's row lock
            CountDownLatch tx2Started = new CountDownLatch(1);
            CountDownLatch tx2CompletedInsert = new CountDownLatch(1);
            AtomicInteger tx2BlockedBeforeCommit = new AtomicInteger(0);

            Future<Long> tx2Future = executor.submit(() -> {
                tx2Started.countDown();
                long rev = insertCategory(tx2, ownerA, "tx2-cat", "From Tx2", 0L);
                tx2CompletedInsert.countDown();
                return rev;
            });

            assertThat(tx2Started.await(5, TimeUnit.SECONDS)).isTrue();

            // Deterministically observe Tx2 waiting on Tx1's lock via pg_stat_activity + pg_blocking_pids
            waitUntilBlockedBy(observer, tx2Pid, tx1Pid, Duration.ofSeconds(5));
            tx2BlockedBeforeCommit.set(1);
            assertThat(tx2CompletedInsert.getCount()).isEqualTo(1L);

            // Different owner (Owner B) must not be blocked while Tx1 holds Owner A's lock
            try (Connection tx3 = openConnection()) {
                long ownerBRev = insertCategory(tx3, ownerB, "tx3-cat", "From Owner B", 0L);
                assertThat(ownerBRev).isEqualTo(1L);
                assertThat(readUserRevision(tx3, ownerB)).isEqualTo(1L);
            }

            // Observer still sees neither Tx1 nor Tx2 before Tx1 commits
            assertThat(readUserRevision(observer, ownerA)).isEqualTo(0L);
            assertThat(countCategories(observer, ownerA)).isEqualTo(0);

            // Commit Tx1 -> revision 1 becomes visible first, and Tx2 unblocks to take revision 2
            tx1.commit();

            long tx2Rev = tx2Future.get(5, TimeUnit.SECONDS);
            assertThat(tx2BlockedBeforeCommit.get()).isEqualTo(1);
            assertThat(tx2Rev).isEqualTo(2L);

            // Before Tx2 commits, observer sees Tx1 (revision 1) and not yet Tx2
            assertThat(readUserRevision(observer, ownerA)).isEqualTo(1L);
            assertThat(readCategoryRevision(observer, ownerA, "tx1-cat")).isEqualTo(1L);
            assertThat(countCategories(observer, ownerA)).isEqualTo(1);

            // Commit Tx2 -> revision 2 becomes visible
            tx2.commit();

            assertThat(readUserRevision(observer, ownerA)).isEqualTo(2L);
            assertThat(readCategoryRevision(observer, ownerA, "tx1-cat")).isEqualTo(1L);
            assertThat(readCategoryRevision(observer, ownerA, "tx2-cat")).isEqualTo(2L);
        }
    }

    @Test
    void should_failWithForeignKeyViolation23503_when_ownerDoesNotExistOnInsertOrUpdate() throws SQLException {
        long missingOwnerId = 999_999_999L;
        try (Connection conn = openConnection()) {
            long validOwner = insertUser(conn, "fk-owner-" + UUID.randomUUID() + "@example.com");

            // INSERT with non-existent owner -> 23503 on all three tables, nothing stored
            assertSqlState23503(() -> insertCategory(conn, missingOwnerId, "missing-cat", "Ghost", 0L));
            assertThat(countCategories(conn, missingOwnerId)).isZero();

            assertSqlState23503(() -> insertTransaction(conn, missingOwnerId, "Ghost tx", 0L));
            assertThat(countTransactions(conn, missingOwnerId)).isZero();

            UUID missingSubId = UUID.randomUUID();
            assertSqlState23503(() -> insertSubscription(conn, missingOwnerId, missingSubId, "Ghost sub", 0L));
            assertThat(countSubscriptions(conn, missingOwnerId)).isZero();

            // Seed valid rows under validOwner
            long catRev = insertCategory(conn, validOwner, "valid-cat", "Real", 0L);
            long txId = insertTransaction(conn, validOwner, "Real tx", 0L);
            long txRev = readTransactionRevision(conn, txId);
            UUID validSubId = UUID.randomUUID();
            long subRev = insertSubscription(conn, validOwner, validSubId, "Real sub", 0L);
            long ownerRevBefore = readUserRevision(conn, validOwner);

            // UPDATE changing owner_id to non-existent owner -> 23503 on all three tables, nothing changed
            assertSqlState23503(() -> updateCategoryOwner(conn, validOwner, "valid-cat", missingOwnerId));
            assertThat(countCategories(conn, missingOwnerId)).isZero();
            assertThat(readCategoryRevision(conn, validOwner, "valid-cat")).isEqualTo(catRev);

            assertSqlState23503(() -> updateTransactionOwner(conn, txId, missingOwnerId));
            assertThat(countTransactions(conn, missingOwnerId)).isZero();
            assertThat(readTransactionOwner(conn, txId)).isEqualTo(validOwner);
            assertThat(readTransactionRevision(conn, txId)).isEqualTo(txRev);

            assertSqlState23503(() -> updateSubscriptionOwner(conn, validOwner, validSubId, missingOwnerId));
            assertThat(countSubscriptions(conn, missingOwnerId)).isZero();
            assertThat(readSubscriptionRevision(conn, validOwner, validSubId)).isEqualTo(subRev);

            assertThat(readUserRevision(conn, validOwner)).isEqualTo(ownerRevBefore);
        }
    }

    @FunctionalInterface
    private interface SqlAction {
        void run() throws SQLException;
    }

    private static void assertSqlState23503(SqlAction action) {
        assertThatThrownBy(action::run)
                .isInstanceOf(SQLException.class)
                .satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("23503"));
    }

    private static void updateCategoryOwner(Connection conn, long ownerId, String id, long newOwnerId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE public.user_category SET owner_id = ? WHERE owner_id = ? AND id = ?")) {
            ps.setLong(1, newOwnerId);
            ps.setLong(2, ownerId);
            ps.setString(3, id);
            ps.executeUpdate();
        }
    }

    private static void updateTransactionOwner(Connection conn, long txId, long newOwnerId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE public.transaction_entity SET owner_id = ? WHERE id = ?")) {
            ps.setLong(1, newOwnerId);
            ps.setLong(2, txId);
            ps.executeUpdate();
        }
    }

    private static void updateSubscriptionOwner(Connection conn, long ownerId, UUID id, long newOwnerId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE public.user_subscription SET owner_id = ? WHERE owner_id = ? AND id = ?")) {
            ps.setLong(1, newOwnerId);
            ps.setLong(2, ownerId);
            ps.setObject(3, id);
            ps.executeUpdate();
        }
    }

    private static int countTransactions(Connection conn, long ownerId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT count(*) FROM public.transaction_entity WHERE owner_id = ?")) {
            ps.setLong(1, ownerId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        }
    }

    private static long readTransactionOwner(Connection conn, long id) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT owner_id FROM public.transaction_entity WHERE id = ?")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    private static int countSubscriptions(Connection conn, long ownerId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT count(*) FROM public.user_subscription WHERE owner_id = ?")) {
            ps.setLong(1, ownerId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        }
    }

    private static long readSubscriptionRevision(Connection conn, long ownerId, UUID id) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT revision FROM public.user_subscription WHERE owner_id = ? AND id = ?")) {
            ps.setLong(1, ownerId);
            ps.setObject(2, id);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    private static Connection openConnection() throws SQLException {
        return DriverManager.getConnection(POSTGRESQL.getJdbcUrl(), POSTGRESQL.getUsername(), POSTGRESQL.getPassword());
    }

    private static int readBackendPid(Connection conn) throws SQLException {
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT pg_backend_pid()")) {
            rs.next();
            return rs.getInt(1);
        }
    }

    private static void waitUntilBlockedBy(Connection observer, int blockedPid, int blockingPid, Duration timeout)
            throws SQLException {
        Instant deadline = Instant.now().plus(timeout);
        String sql = """
                SELECT wait_event_type, pg_blocking_pids(pid)
                FROM pg_stat_activity
                WHERE pid = ?
                """;
        while (Instant.now().isBefore(deadline)) {
            try (PreparedStatement ps = observer.prepareStatement(sql)) {
                ps.setInt(1, blockedPid);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        String waitEventType = rs.getString(1);
                        Array blockingArray = rs.getArray(2);
                        Integer[] blockingPids = blockingArray != null ? (Integer[]) blockingArray.getArray() : new Integer[0];
                        if ("Lock".equals(waitEventType) && Arrays.asList(blockingPids).contains(blockingPid)) {
                            return;
                        }
                    }
                }
            }
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10));
        }
        throw new AssertionError("Expected backend pid " + blockedPid + " to be blocked by pid " + blockingPid);
    }

    private static long insertUser(Connection conn, String email) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO public.app_user (email, password, role) VALUES (?, 'pw', 'USER') RETURNING id")) {
            ps.setString(1, email);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    private static long readUserRevision(Connection conn, long ownerId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("SELECT revision FROM public.app_user WHERE id = ?")) {
            ps.setLong(1, ownerId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    private static long insertCategory(Connection conn, long ownerId, String id, String name, long clientRevision)
            throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("""
                INSERT INTO public.user_category (owner_id, id, name, deleted, updated_at, revision)
                VALUES (?, ?, ?, false, 1000, ?)
                RETURNING revision
                """)) {
            ps.setLong(1, ownerId);
            ps.setString(2, id);
            ps.setString(3, name);
            ps.setLong(4, clientRevision);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    private static long updateCategory(Connection conn, long ownerId, String id, String name, long clientRevision)
            throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("""
                UPDATE public.user_category
                SET name = ?, revision = ?
                WHERE owner_id = ? AND id = ?
                RETURNING revision
                """)) {
            ps.setString(1, name);
            ps.setLong(2, clientRevision);
            ps.setLong(3, ownerId);
            ps.setString(4, id);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    private static int countCategories(Connection conn, long ownerId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT count(*) FROM public.user_category WHERE owner_id = ?")) {
            ps.setLong(1, ownerId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        }
    }

    private static long readCategoryRevision(Connection conn, long ownerId, String id) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT revision FROM public.user_category WHERE owner_id = ? AND id = ?")) {
            ps.setLong(1, ownerId);
            ps.setString(2, id);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    private static long insertTransaction(Connection conn, Long ownerId, String description, long clientRevision)
            throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("""
                INSERT INTO public.transaction_entity
                    (description, amount, category, owner_id, occurred_at, currency, category_id, day, deleted, updated_at, revision)
                VALUES (?, 1500, 'COMIDA', ?, NOW(), 'ARS', 'comida', DATE '2026-03-15', false, 1000, ?)
                RETURNING id
                """)) {
            ps.setString(1, description);
            if (ownerId == null) {
                ps.setNull(2, Types.BIGINT);
            } else {
                ps.setLong(2, ownerId);
            }
            ps.setLong(3, clientRevision);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    private static long readTransactionRevision(Connection conn, long id) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("SELECT revision FROM public.transaction_entity WHERE id = ?")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    private static long updateTransaction(Connection conn, long id, String description, long clientRevision)
            throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("""
                UPDATE public.transaction_entity
                SET description = ?, revision = ?
                WHERE id = ?
                RETURNING revision
                """)) {
            ps.setString(1, description);
            ps.setLong(2, clientRevision);
            ps.setLong(3, id);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    private static long insertSubscription(Connection conn, long ownerId, UUID id, String name, long clientRevision)
            throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("""
                INSERT INTO public.user_subscription
                    (owner_id, id, name, service, account, note, plans, created, ended, deleted, updated_at, revision)
                VALUES (?, ?, ?, 'streaming', 'personal', '', '[{"from":"2026-01-01","amountCents":1000,"currency":"ARS","paused":false,"every":"month","start":"2026-01-01","freeEvery":null,"instalments":null}]'::jsonb, DATE '2026-01-01', false, false, 1000, ?)
                RETURNING revision
                """)) {
            ps.setLong(1, ownerId);
            ps.setObject(2, id);
            ps.setString(3, name);
            ps.setLong(4, clientRevision);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    private static long updateSubscription(Connection conn, long ownerId, UUID id, String name, long clientRevision)
            throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("""
                UPDATE public.user_subscription
                SET name = ?, revision = ?
                WHERE owner_id = ? AND id = ?
                RETURNING revision
                """)) {
            ps.setString(1, name);
            ps.setLong(2, clientRevision);
            ps.setLong(3, ownerId);
            ps.setObject(4, id);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }
}
