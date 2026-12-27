package dio.budgeting.application.v1;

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
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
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
                    tx.getUpdatedAt()
            );
            byOwnerAndExternalId.put(key(tx.getOwnerId(), tx.getExternalId()), persisted);
            return persisted;
        }

        @Override
        public Optional<Transaction> findByIdAndOwnerId(TransactionId id, Long ownerId) {
            return Optional.empty();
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
