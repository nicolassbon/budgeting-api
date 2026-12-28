package dio.budgeting.application.v1;

import dio.budgeting.domain.Category;
import dio.budgeting.domain.Currency;
import dio.budgeting.domain.DashboardAggregate;
import dio.budgeting.domain.Transaction;
import dio.budgeting.domain.TransactionHistoryCriteria;
import dio.budgeting.domain.TransactionHistoryEntry;
import dio.budgeting.domain.TransactionId;
import dio.budgeting.domain.TransactionRepository;
import dio.budgeting.domain.category.UserCategory;
import dio.budgeting.domain.category.UserCategoryRepository;
import dio.budgeting.domain.category.V1Category;
import dio.budgeting.domain.expense.ExpenseChangeLogEntry;
import dio.budgeting.domain.expense.ExpenseChangeLogRepository;
import dio.budgeting.domain.expense.V1Expense;
import dio.budgeting.domain.subscription.PlanInterval;
import dio.budgeting.domain.subscription.SubscriptionPlan;
import dio.budgeting.domain.subscription.UserSubscriptionRepository;
import dio.budgeting.domain.subscription.V1Subscription;
import dio.budgeting.domain.sync.RecordApplyOutcome;
import dio.budgeting.domain.sync.RecordChangeLogRepository;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class V1RecordSyncServiceTest {

    private static final Instant FROZEN_NOW = Instant.parse("2026-04-01T12:00:00Z");
    private static final long NOW_MILLIS = FROZEN_NOW.toEpochMilli();

    @Test
    void shouldClampFutureUpdatedAtAndApplySecondIncreasingEditUnderFrozenClockForAllThreeKinds() {
        var categoryRepo = new InMemoryCategoryRepo();
        var txRepo = new InMemoryTxRepo();
        var subRepo = new InMemorySubRepo();
        var expenseLogRepo = new InMemoryExpenseLogRepo();
        var recordLogRepo = new InMemoryRecordLogRepo();
        var service = new V1RecordSyncService(
                categoryRepo,
                txRepo,
                subRepo,
                expenseLogRepo,
                recordLogRepo,
                Clock.fixed(FROZEN_NOW, ZoneOffset.UTC)
        );

        long future1 = NOW_MILLIS + 60_000L;
        long future2 = NOW_MILLIS + 60_005L;

        // Category: two future edits in increasing order under frozen clock
        assertThat(service.applyCategory(1L, new V1Category("custom-1", "First", false, future1)))
                .isEqualTo(RecordApplyOutcome.APPLIED);
        assertThat(categoryRepo.findByOwnerIdAndId(1L, "custom-1").orElseThrow().updatedAt())
                .isEqualTo(NOW_MILLIS);
        assertThat(recordLogRepo.categoryLogs).isEmpty();

        assertThat(service.applyCategory(1L, new V1Category("custom-1", "Second", false, future2)))
                .isEqualTo(RecordApplyOutcome.APPLIED);
        UserCategory storedCat = categoryRepo.findByOwnerIdAndId(1L, "custom-1").orElseThrow();
        assertThat(storedCat.name()).isEqualTo("Second");
        assertThat(storedCat.updatedAt()).isEqualTo(NOW_MILLIS);
        assertThat(recordLogRepo.categoryLogs).hasSize(1);
        assertThat(recordLogRepo.categoryLogs.getFirst().outcome()).isEqualTo("replaced");
        assertThat(recordLogRepo.categoryLogs.getFirst().record().name()).isEqualTo("First");

        // Expense: two future edits in increasing order under frozen clock
        UUID expId = UUID.randomUUID();
        assertThat(service.applyExpense(1L, new V1Expense(
                expId, "First coffee", 1500L, Currency.ARS, "comida", LocalDate.of(2026, 4, 1), false, future1
        ))).isEqualTo(RecordApplyOutcome.APPLIED);
        assertThat(txRepo.findByOwnerIdAndExternalId(1L, expId).orElseThrow().getUpdatedAt())
                .isEqualTo(NOW_MILLIS);
        assertThat(expenseLogRepo.entries).isEmpty();

        assertThat(service.applyExpense(1L, new V1Expense(
                expId, "Second coffee", 1800L, Currency.ARS, "comida", LocalDate.of(2026, 4, 1), false, future2
        ))).isEqualTo(RecordApplyOutcome.APPLIED);
        Transaction storedTx = txRepo.findByOwnerIdAndExternalId(1L, expId).orElseThrow();
        assertThat(storedTx.getDescription()).isEqualTo("Second coffee");
        assertThat(storedTx.getUpdatedAt()).isEqualTo(NOW_MILLIS);
        assertThat(storedTx.getClientUpdatedAt()).isEqualTo(future2);
        assertThat(expenseLogRepo.entries).hasSize(1);
        assertThat(expenseLogRepo.entries.getFirst().outcome()).isEqualTo("replaced");
        assertThat(expenseLogRepo.entries.getFirst().description()).isEqualTo("First coffee");

        // Subscription: two future edits in increasing order under frozen clock
        UUID subId = UUID.randomUUID();
        SubscriptionPlan plan = new SubscriptionPlan(
                LocalDate.of(2026, 1, 1), false, 500000L, Currency.ARS, PlanInterval.MONTH, LocalDate.of(2026, 1, 1), null, null
        );
        assertThat(service.applySubscription(1L, new V1Subscription(
                subId, "Plan A", "netflix", "Visa", "", List.of(plan), LocalDate.of(2026, 1, 1), false, false, future1
        ))).isEqualTo(RecordApplyOutcome.APPLIED);
        assertThat(subRepo.findByOwnerIdAndId(1L, subId).orElseThrow().updatedAt())
                .isEqualTo(NOW_MILLIS);
        assertThat(recordLogRepo.subscriptionLogs).isEmpty();

        assertThat(service.applySubscription(1L, new V1Subscription(
                subId, "Plan B", "netflix", "Visa", "", List.of(plan), LocalDate.of(2026, 1, 1), false, false, future2
        ))).isEqualTo(RecordApplyOutcome.APPLIED);
        V1Subscription storedSub = subRepo.findByOwnerIdAndId(1L, subId).orElseThrow();
        assertThat(storedSub.name()).isEqualTo("Plan B");
        assertThat(storedSub.updatedAt()).isEqualTo(NOW_MILLIS);
        assertThat(recordLogRepo.subscriptionLogs).hasSize(1);
        assertThat(recordLogRepo.subscriptionLogs.getFirst().outcome()).isEqualTo("replaced");
        assertThat(recordLogRepo.subscriptionLogs.getFirst().record().name()).isEqualTo("Plan A");
    }

    @Test
    void shouldDiscardSameUpdatedAtInSyncWithoutIdenticalShortcut() {
        var categoryRepo = new InMemoryCategoryRepo();
        var txRepo = new InMemoryTxRepo();
        var subRepo = new InMemorySubRepo();
        var expenseLogRepo = new InMemoryExpenseLogRepo();
        var recordLogRepo = new InMemoryRecordLogRepo();
        var service = new V1RecordSyncService(
                categoryRepo,
                txRepo,
                subRepo,
                expenseLogRepo,
                recordLogRepo,
                Clock.fixed(FROZEN_NOW, ZoneOffset.UTC)
        );

        UUID expId = UUID.randomUUID();
        V1Expense expense = new V1Expense(
                expId, "Coffee", 1500L, Currency.ARS, "comida", LocalDate.of(2026, 4, 1), false, 5000L
        );
        assertThat(service.applyExpense(1L, expense)).isEqualTo(RecordApplyOutcome.APPLIED);

        // Even an identical payload with the same updatedAt is discarded in sync (changeId handles retries)
        assertThat(service.applyExpense(1L, expense)).isEqualTo(RecordApplyOutcome.DISCARDED);
        assertThat(expenseLogRepo.entries).hasSize(1);
        assertThat(expenseLogRepo.entries.getFirst().outcome()).isEqualTo("discarded");
    }

    private record LoggedCategory(Long ownerId, String outcome, V1Category record, Instant loggedAt) {
    }

    private record LoggedSubscription(Long ownerId, String outcome, V1Subscription record, Instant loggedAt) {
    }

    private static final class InMemoryRecordLogRepo implements RecordChangeLogRepository {
        final List<LoggedCategory> categoryLogs = new ArrayList<>();
        final List<LoggedSubscription> subscriptionLogs = new ArrayList<>();

        @Override
        public void saveCategoryChange(Long ownerId, String outcome, V1Category record, Instant loggedAt) {
            categoryLogs.add(new LoggedCategory(ownerId, outcome, record, loggedAt));
        }

        @Override
        public void saveSubscriptionChange(Long ownerId, String outcome, V1Subscription record, Instant loggedAt) {
            subscriptionLogs.add(new LoggedSubscription(ownerId, outcome, record, loggedAt));
        }
    }

    private static final class InMemoryExpenseLogRepo implements ExpenseChangeLogRepository {
        final List<ExpenseChangeLogEntry> entries = new ArrayList<>();

        @Override
        public void save(ExpenseChangeLogEntry entry) {
            entries.add(entry);
        }
    }

    private static final class InMemoryCategoryRepo implements UserCategoryRepository {
        private final Map<String, UserCategory> store = new HashMap<>();

        @Override
        public void saveAll(List<UserCategory> categories) {
            for (UserCategory c : categories) {
                save(c);
            }
        }

        @Override
        public List<UserCategory> findByOwnerId(Long ownerId) {
            return store.values().stream().filter(c -> c.ownerId().equals(ownerId)).toList();
        }

        @Override
        public Optional<UserCategory> findByOwnerIdAndId(Long ownerId, String id) {
            return Optional.ofNullable(store.get(ownerId + ":" + id));
        }

        @Override
        public UserCategory save(UserCategory category) {
            store.put(category.ownerId() + ":" + category.id(), category);
            return category;
        }
    }

    private static final class InMemorySubRepo implements UserSubscriptionRepository {
        private final Map<String, V1Subscription> store = new HashMap<>();

        @Override
        public List<V1Subscription> findActiveByOwnerId(Long ownerId) {
            return store.entrySet().stream()
                    .filter(e -> e.getKey().startsWith(ownerId + ":"))
                    .map(Map.Entry::getValue)
                    .filter(s -> !s.deleted())
                    .toList();
        }

        @Override
        public Optional<V1Subscription> findByOwnerIdAndId(Long ownerId, UUID id) {
            return Optional.ofNullable(store.get(ownerId + ":" + id));
        }

        @Override
        public V1Subscription save(Long ownerId, V1Subscription subscription) {
            store.put(ownerId + ":" + subscription.id(), subscription);
            return subscription;
        }
    }

    private static final class InMemoryTxRepo implements TransactionRepository {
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
            byOwnerAndExternalId.put(tx.getOwnerId() + ":" + tx.getExternalId(), persisted);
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
            return Optional.ofNullable(byOwnerAndExternalId.get(ownerId + ":" + externalId));
        }

        @Override
        public List<Transaction> findV1Expenses(Long ownerId, LocalDate from, LocalDate to, Optional<String> categoryId) {
            return List.of();
        }
    }
}
