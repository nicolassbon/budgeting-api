package dio.budgeting.application.v1;

import dio.budgeting.application.TransactionService;
import dio.budgeting.application.input.PersistTransactionInput;
import dio.budgeting.application.port.out.TransactionRunner;
import dio.budgeting.domain.Category;
import dio.budgeting.domain.Currency;
import dio.budgeting.domain.DashboardAggregate;
import dio.budgeting.domain.Transaction;
import dio.budgeting.domain.TransactionHistoryCriteria;
import dio.budgeting.domain.TransactionHistoryEntry;
import dio.budgeting.domain.TransactionId;
import dio.budgeting.domain.TransactionRepository;
import dio.budgeting.domain.expense.ExpenseChangeLogEntry;
import dio.budgeting.domain.expense.ExpenseChangeLogRepository;
import dio.budgeting.domain.expense.V1Expense;
import dio.budgeting.domain.user.User;
import dio.budgeting.domain.user.UserRepository;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

class V1ExpenseServiceTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-03-20T15:00:00Z");

    @Test
    void shouldClampFutureUpdatedAtAndEnforceConflictRulesWithoutSpring() {
        var txRepo = new InMemoryTransactionRepository();
        var logRepo = new InMemoryChangeLogRepository();
        var userRepo = new LockingUserRepository();
        var clock = Clock.fixed(FIXED_NOW, ZoneOffset.UTC);
        var service = new V1ExpenseService(txRepo, logRepo, userRepo, new DirectTransactionRunner(), clock);

        UUID id = UUID.randomUUID();
        long futureUpdatedAt = FIXED_NOW.plusSeconds(600).toEpochMilli();

        // Create with future updatedAt -> clamped to clock.millis()
        V1Expense created = service.put(1L, new V1Expense(
                id, "Coffee", 1500L, Currency.ARS, "comida", LocalDate.of(2026, 3, 20), false, futureUpdatedAt
        ));
        assertThat(created.updatedAt()).isEqualTo(FIXED_NOW.toEpochMilli());
        assertThat(userRepo.lockedOwnerIds).containsExactly(1L);
        assertThat(logRepo.entries).isEmpty();

        // Identical repeat -> no log
        V1Expense repeated = service.put(1L, created);
        assertThat(repeated).isEqualTo(created);
        assertThat(logRepo.entries).isEmpty();

        // Tie on updatedAt with different description -> stored wins, incoming logged as discarded
        V1Expense tie = service.put(1L, new V1Expense(
                id, "Tie", 1600L, Currency.ARS, "comida", LocalDate.of(2026, 3, 20), false, FIXED_NOW.toEpochMilli()
        ));
        assertThat(tie.description()).isEqualTo("Coffee");
        assertThat(logRepo.entries).hasSize(1);
        assertThat(logRepo.entries.getFirst().outcome()).isEqualTo("discarded");

        // deleted=true with lower updatedAt beats deleted=false -> stored logged as replaced
        V1Expense deleted = service.put(1L, new V1Expense(
                id, "Coffee", 1500L, Currency.ARS, "comida", LocalDate.of(2026, 3, 20), true, 10L
        ));
        assertThat(deleted.deleted()).isTrue();
        assertThat(logRepo.entries).hasSize(2);
        assertThat(logRepo.entries.get(1).outcome()).isEqualTo("replaced");
    }

    @Test
    void shouldTreatRepeatedClampedFuturePutAsIdenticalWhenClockAdvancesPastSkew() {
        var txRepo = new InMemoryTransactionRepository();
        var logRepo = new InMemoryChangeLogRepository();
        var userRepo = new LockingUserRepository();
        var clock = new MutableClock(FIXED_NOW);
        var service = new V1ExpenseService(txRepo, logRepo, userRepo, new DirectTransactionRunner(), clock);

        UUID id = UUID.randomUUID();
        long futureUpdatedAt = FIXED_NOW.plusSeconds(2).toEpochMilli();
        V1Expense originalRequest = new V1Expense(
                id, "Coffee", 1500L, Currency.ARS, "comida", LocalDate.of(2026, 3, 20), false, futureUpdatedAt
        );

        V1Expense first = service.put(1L, originalRequest);
        assertThat(first.updatedAt()).isEqualTo(FIXED_NOW.toEpochMilli());
        assertThat(logRepo.entries).isEmpty();

        // Retry while phone updatedAt is still in the future
        clock.set(FIXED_NOW.plusSeconds(1));
        V1Expense beforeSkew = service.put(1L, originalRequest);
        assertThat(beforeSkew).isEqualTo(first);
        assertThat(logRepo.entries).isEmpty();

        // Retry when server clock equals the original phone updatedAt
        clock.set(FIXED_NOW.plusSeconds(2));
        V1Expense atSkew = service.put(1L, originalRequest);
        assertThat(atSkew).isEqualTo(first);
        assertThat(logRepo.entries).isEmpty();

        // Retry after server clock passes the original phone updatedAt
        clock.set(FIXED_NOW.plusSeconds(5));
        V1Expense afterSkew = service.put(1L, originalRequest);
        assertThat(afterSkew).isEqualTo(first);
        assertThat(txRepo.findByOwnerIdAndExternalId(1L, id).orElseThrow().getUpdatedAt())
                .isEqualTo(FIXED_NOW.toEpochMilli());
        assertThat(logRepo.entries).isEmpty();

        // Different content with future updatedAt still follows 5, 4, 3, 6
        Instant t3 = FIXED_NOW.plusSeconds(10);
        clock.set(t3);
        long laterFuture = t3.plusSeconds(60).toEpochMilli();
        V1Expense changed = service.put(1L, new V1Expense(
                id, "Coffee & cake", 2500L, Currency.ARS, "comida", LocalDate.of(2026, 3, 20), false, laterFuture
        ));
        assertThat(changed.description()).isEqualTo("Coffee & cake");
        assertThat(changed.updatedAt()).isEqualTo(t3.toEpochMilli());
        assertThat(logRepo.entries).hasSize(1);
        assertThat(logRepo.entries.getFirst().outcome()).isEqualTo("replaced");
        assertThat(logRepo.entries.getFirst().description()).isEqualTo("Coffee");
    }

    @Test
    void shouldStoreOriginalUpdatedAtForNewTombstoneSoRetryAfterClockPassesIsIdempotent() {
        var txRepo = new InMemoryTransactionRepository();
        var logRepo = new InMemoryChangeLogRepository();
        var userRepo = new LockingUserRepository();
        var clock = new MutableClock(FIXED_NOW);
        var service = new V1ExpenseService(txRepo, logRepo, userRepo, new DirectTransactionRunner(), clock);

        UUID id = UUID.randomUUID();
        long futureUpdatedAt = FIXED_NOW.plusSeconds(2).toEpochMilli();
        V1Expense tombstone = new V1Expense(
                id, "Gone", 1000L, Currency.ARS, "comida", LocalDate.of(2026, 3, 20), true, futureUpdatedAt
        );

        V1Expense created = service.put(1L, tombstone);
        assertThat(created.deleted()).isTrue();
        assertThat(created.updatedAt()).isEqualTo(FIXED_NOW.toEpochMilli());
        assertThat(logRepo.entries).isEmpty();

        clock.set(FIXED_NOW.plusSeconds(5));
        V1Expense retried = service.put(1L, tombstone);
        assertThat(retried).isEqualTo(created);
        assertThat(logRepo.entries).isEmpty();
    }

    @Test
    void shouldApplyNewerSameContentSaveFromFastClockSoIntermediateEditLoses() {
        var txRepo = new InMemoryTransactionRepository();
        var logRepo = new InMemoryChangeLogRepository();
        var userRepo = new LockingUserRepository();
        var clock = new MutableClock(FIXED_NOW);
        var service = new V1ExpenseService(txRepo, logRepo, userRepo, new DirectTransactionRunner(), clock);

        UUID id = UUID.randomUUID();
        long now = FIXED_NOW.toEpochMilli();
        LocalDate day = LocalDate.of(2026, 3, 20);

        service.put(1L, new V1Expense(id, "A", 100L, Currency.ARS, "comida", day, false, now - 60_000));
        V1Expense reasserted = service.put(1L, new V1Expense(id, "A", 100L, Currency.ARS, "comida", day, false, now + 600_000));
        assertThat(reasserted.updatedAt()).isEqualTo(now);
        assertThat(logRepo.entries).hasSize(1);
        assertThat(logRepo.entries.getFirst().outcome()).isEqualTo("replaced");

        clock.set(FIXED_NOW.plusSeconds(5));
        V1Expense intermediate = service.put(1L, new V1Expense(id, "OLDER", 100L, Currency.ARS, "comida", day, false, now - 30_000));
        assertThat(intermediate.description()).isEqualTo("A");
        assertThat(txRepo.findByOwnerIdAndExternalId(1L, id).orElseThrow().getDescription()).isEqualTo("A");
        assertThat(logRepo.entries).hasSize(2);
        assertThat(logRepo.entries.get(1).outcome()).isEqualTo("discarded");
    }

    @Test
    void shouldNotTreatAppRetryAsRepeatAfterWebEditClearsOriginalUpdatedAt() {
        var txRepo = new InMemoryTransactionRepository();
        var logRepo = new InMemoryChangeLogRepository();
        var userRepo = new LockingUserRepository();
        var clock = new MutableClock(FIXED_NOW);
        var v1Service = new V1ExpenseService(txRepo, logRepo, userRepo, new DirectTransactionRunner(), clock);
        var webService = new TransactionService(
                txRepo, () -> 1L, userRepo, new DirectTransactionRunner(), clock
        );

        UUID id = UUID.randomUUID();
        long futureUpdatedAt = FIXED_NOW.plusSeconds(2).toEpochMilli();
        LocalDate day = LocalDate.of(2026, 3, 20);
        V1Expense originalRequest = new V1Expense(id, "Coffee", 1500L, Currency.ARS, "comida", day, false, futureUpdatedAt);

        v1Service.put(1L, originalRequest);
        Transaction storedAfterApp = txRepo.findByOwnerIdAndExternalId(1L, id).orElseThrow();

        // Web edits the same expense at t+5s with the same visible content -> updatedAt becomes t+5s, original clientUpdatedAt cleared
        clock.set(FIXED_NOW.plusSeconds(5));
        webService.update(
                storedAfterApp.getId().id(),
                new PersistTransactionInput("Coffee", 1500L, Category.COMIDA, null)
        );
        assertThat(txRepo.findByOwnerIdAndExternalId(1L, id).orElseThrow().getClientUpdatedAt()).isNull();

        // App retries original PUT (updatedAt = t+2s < stored t+5s) -> must NOT be treated as an idempotent repeat; it loses and is logged as discarded
        V1Expense retried = v1Service.put(1L, originalRequest);
        assertThat(retried.updatedAt()).isEqualTo(FIXED_NOW.plusSeconds(5).toEpochMilli());
        assertThat(logRepo.entries).hasSize(1);
        assertThat(logRepo.entries.getFirst().outcome()).isEqualTo("discarded");
        assertThat(logRepo.entries.getFirst().updatedAt()).isEqualTo(futureUpdatedAt);
    }

    @Test
    void shouldTreatEchoedSanitizedWebDescriptionsAsIdenticalWithoutLogging() {
        var txRepo = new InMemoryTransactionRepository();
        var logRepo = new InMemoryChangeLogRepository();
        var userRepo = new LockingUserRepository();
        var clock = Clock.fixed(FIXED_NOW, ZoneOffset.UTC);
        var service = new V1ExpenseService(txRepo, logRepo, userRepo, new DirectTransactionRunner(), clock);

        UUID nullDescId = UUID.randomUUID();
        UUID emptyDescId = UUID.randomUUID();
        UUID longDescId = UUID.randomUUID();
        String long230 = "a".repeat(230);
        LocalDate day = LocalDate.of(2026, 3, 20);

        txRepo.save(new Transaction(
                new TransactionId(), null, 1000L, Category.COMIDA, 1L, FIXED_NOW,
                nullDescId, Currency.ARS, "comida", day, false, 100L
        ));
        txRepo.save(new Transaction(
                new TransactionId(), "", 2000L, Category.COMIDA, 1L, FIXED_NOW,
                emptyDescId, Currency.ARS, "comida", day, false, 100L
        ));
        txRepo.save(new Transaction(
                new TransactionId(), long230, 3000L, Category.COMIDA, 1L, FIXED_NOW,
                longDescId, Currency.ARS, "comida", day, false, 100L
        ));

        List<V1Expense> listed = service.list(1L, day, day, Optional.empty());
        assertThat(listed).hasSize(3);

        for (V1Expense fromGet : listed) {
            V1Expense echoed = service.put(1L, fromGet);
            assertThat(echoed).isEqualTo(fromGet);
        }

        assertThat(logRepo.entries).isEmpty();
        assertThat(txRepo.findByOwnerIdAndExternalId(1L, nullDescId).orElseThrow().getDescription()).isNull();
        assertThat(txRepo.findByOwnerIdAndExternalId(1L, emptyDescId).orElseThrow().getDescription()).isEmpty();
        assertThat(txRepo.findByOwnerIdAndExternalId(1L, longDescId).orElseThrow().getDescription()).isEqualTo(long230);
    }

    private static final class MutableClock extends Clock {
        private final AtomicReference<Instant> current;

        private MutableClock(Instant initial) {
            this.current = new AtomicReference<>(initial);
        }

        void set(Instant instant) {
            current.set(instant);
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

    private static final class DirectTransactionRunner implements TransactionRunner {
        @Override
        public <T> T execute(Supplier<T> action) {
            return action.get();
        }

        @Override
        public <T> T executeReadOnly(Supplier<T> action) {
            return action.get();
        }
    }

    private static final class LockingUserRepository implements UserRepository {
        final List<Long> lockedOwnerIds = new ArrayList<>();

        @Override
        public Optional<User> findById(Long id) {
            return Optional.empty();
        }

        @Override
        public Optional<User> findByEmail(String email) {
            return Optional.empty();
        }

        @Override
        public Optional<User> findBySub(UUID sub) {
            return Optional.empty();
        }

        @Override
        public void lockById(Long id) {
            lockedOwnerIds.add(id);
        }

        @Override
        public User save(User user) {
            return user;
        }
    }

    private static final class InMemoryChangeLogRepository implements ExpenseChangeLogRepository {
        final List<ExpenseChangeLogEntry> entries = new ArrayList<>();

        @Override
        public void save(ExpenseChangeLogEntry entry) {
            entries.add(entry);
        }
    }

    private static final class InMemoryTransactionRepository implements TransactionRepository {
        private final Map<String, Transaction> byOwnerAndExternalId = new HashMap<>();
        private long seq = 1L;

        @Override
        public Transaction save(Transaction tx) {
            Long id = tx.getId() != null && tx.getId().id() != null ? tx.getId().id() : seq++;
            Transaction persisted = new Transaction(
                    new TransactionId(id),
                    tx.getDescription(),
                    tx.getAmountCents(),
                    tx.getCategory(),
                    tx.getOwnerId(),
                    tx.getOccurredAt(),
                    tx.getExternalId(),
                    tx.getCurrency(),
                    tx.getCategoryId(),
                    tx.getDay(),
                    tx.isDeleted(),
                    tx.getUpdatedAt(),
                    tx.getClientUpdatedAt()
            );
            byOwnerAndExternalId.put(key(tx.getOwnerId(), tx.getExternalId()), persisted);
            return persisted;
        }

        @Override
        public Optional<Transaction> findByIdAndOwnerId(TransactionId id, Long ownerId) {
            return byOwnerAndExternalId.values().stream()
                    .filter(tx -> tx.getId().equals(id) && tx.getOwnerId().equals(ownerId))
                    .findFirst();
        }

        @Override
        public List<Transaction> findAllByCategoryAndOwnerId(Category category, Long ownerId) {
            return List.of();
        }

        @Override
        public List<TransactionHistoryEntry> findHistory(TransactionHistoryCriteria criteria) {
            return List.of();
        }

        @Override
        public DashboardAggregate aggregateByOwnerAndPeriod(Long ownerId, Instant from, Instant to) {
            return new DashboardAggregate(0L, 0L, List.of());
        }

        @Override
        public Optional<Transaction> findByOwnerIdAndExternalId(Long ownerId, UUID externalId) {
            return Optional.ofNullable(byOwnerAndExternalId.get(key(ownerId, externalId)));
        }

        @Override
        public List<Transaction> findV1Expenses(Long ownerId, LocalDate from, LocalDate to, Optional<String> categoryId) {
            return byOwnerAndExternalId.values().stream()
                    .filter(tx -> tx.getOwnerId().equals(ownerId))
                    .filter(tx -> !tx.isDeleted())
                    .filter(tx -> !tx.getDay().isBefore(from) && !tx.getDay().isAfter(to))
                    .filter(tx -> categoryId.isEmpty() || categoryId.get().equals(tx.getCategoryId()))
                    .sorted(Comparator.comparing(Transaction::getDay).reversed()
                            .thenComparing(Comparator.comparingLong(Transaction::getUpdatedAt).reversed())
                            .thenComparing(Transaction::getExternalId, Comparator.reverseOrder()))
                    .toList();
        }

        private static String key(Long ownerId, UUID externalId) {
            return ownerId + ":" + externalId;
        }
    }
}
