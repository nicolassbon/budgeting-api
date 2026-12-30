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
import dio.budgeting.domain.category.UserCategory;
import dio.budgeting.domain.category.UserCategoryRepository;
import dio.budgeting.domain.category.V1Category;
import dio.budgeting.domain.expense.ExpenseChangeLogEntry;
import dio.budgeting.domain.expense.ExpenseChangeLogRepository;
import dio.budgeting.domain.expense.V1Expense;
import dio.budgeting.domain.subscription.UserSubscriptionRepository;
import dio.budgeting.domain.subscription.V1Subscription;
import dio.budgeting.domain.sync.RecordChangeLogRepository;
import dio.budgeting.domain.sync.SyncBatchRepository;
import dio.budgeting.domain.sync.SyncChange;
import dio.budgeting.domain.sync.SyncChangeRepository;
import dio.budgeting.domain.sync.SyncChangeStatus;
import dio.budgeting.domain.sync.SyncReadRepository;
import dio.budgeting.domain.user.User;
import dio.budgeting.domain.user.UserRepository;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

class V1SyncServiceTest {

    private static final Long OWNER_ID = 1L;
    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-03-15T15:00:00Z"), ZoneOffset.UTC);

    @Test
    void should_pageWithoutRepeats_when_winnersPartiallyFillPageAndMoreRecordsRemain() {
        FakeSyncStore store = new FakeSyncStore();
        V1SyncService service = new V1SyncService(
                store.userRepository(),
                new V1RecordSyncService(
                        store.categoryRepository(),
                        store.transactionRepository(),
                        store.subscriptionRepository(),
                        store.expenseChangeLogRepository(),
                        store.recordChangeLogRepository(),
                        FIXED_CLOCK
                ),
                store.syncChangeRepository(),
                store.syncReadRepository(),
                store.syncBatchRepository(),
                new ImmediateTransactionRunner()
        );

        // Seed 495 existing categories: 490 at revisions 1..490 (<= cursor 490) and 5 at revisions 491..495 (> cursor 490).
        List<String> winnerIds = new ArrayList<>(495);
        for (int i = 1; i <= 495; i++) {
            String id = String.format("winner-%03d", i);
            winnerIds.add(id);
            store.putCategory(OWNER_ID, new V1Category(id, "Winner " + i, false, 5_000L));
        }
        long clientCursor = 490L;

        // Seed 15 newer categories at revisions 496..510 (> clientCursor).
        List<String> newerIds = new ArrayList<>(15);
        for (int i = 1; i <= 15; i++) {
            String id = String.format("newer-%02d", i);
            newerIds.add(id);
            store.putCategory(OWNER_ID, new V1Category(id, "Newer " + i, false, 5_000L));
        }

        // Send 495 stale changes targeting every winner so all 495 are discarded and their winners fill 495 of 500 slots.
        List<V1SyncChangeCommand> staleChanges = new ArrayList<>(495);
        for (String winnerId : winnerIds) {
            staleChanges.add(new V1SyncChangeCommand.CategoryChange(
                    UUID.randomUUID(),
                    new V1Category(winnerId, "Stale", false, 1_000L)
            ));
        }

        V1SyncResult page1 = service.sync(OWNER_ID, clientCursor, staleChanges);

        assertThat(page1.results()).hasSize(495);
        assertThat(page1.results()).allSatisfy(result -> assertThat(result.status()).isEqualTo(SyncChangeStatus.DISCARDED));
        assertThat(page1.hasMore()).isTrue();
        assertThat(totalRecords(page1)).isEqualTo(V1SyncService.PAGE_LIMIT);
        // 495 winners (covering revisions 491..495) + 5 of the 15 newer records (revisions 496..500) => cursor at 500.
        assertThat(page1.cursor()).isEqualTo(500L);

        Set<String> seenIds = new HashSet<>();
        for (V1Category category : page1.categories()) {
            assertThat(seenIds.add(category.id()))
                    .as("Page 1 must not repeat category %s", category.id())
                    .isTrue();
        }

        // Follow pages with no new changes until hasMore is false.
        long nextCursor = page1.cursor();
        boolean hasMore = page1.hasMore();
        int pagesFollowed = 0;
        while (hasMore) {
            V1SyncResult nextPage = service.sync(OWNER_ID, nextCursor, List.of());
            pagesFollowed++;
            assertThat(totalRecords(nextPage)).isLessThanOrEqualTo(V1SyncService.PAGE_LIMIT);
            for (V1Category category : nextPage.categories()) {
                assertThat(seenIds.add(category.id()))
                        .as("Follow-up page %d must not repeat category %s", pagesFollowed, category.id())
                        .isTrue();
            }
            nextCursor = nextPage.cursor();
            hasMore = nextPage.hasMore();
        }

        assertThat(pagesFollowed).isEqualTo(1);
        assertThat(nextCursor).isEqualTo(510L);
        assertThat(seenIds).hasSize(510);
        assertThat(seenIds).containsAll(winnerIds);
        assertThat(seenIds).containsAll(newerIds);
    }

    private static int totalRecords(V1SyncResult result) {
        return result.categories().size() + result.expenses().size() + result.subscriptions().size();
    }

    private static final class ImmediateTransactionRunner implements TransactionRunner {
        @Override
        public <T> T execute(Supplier<T> work) {
            return work.get();
        }

        @Override
        public <T> T executeReadOnly(Supplier<T> work) {
            return work.get();
        }
    }

    private static final class FakeSyncStore {
        private long revision = 0L;
        private final Map<String, SyncReadRepository.RevisionedCategory> categories = new HashMap<>();
        private final Map<UUID, SyncReadRepository.RevisionedExpense> expenses = new HashMap<>();
        private final Map<UUID, SyncReadRepository.RevisionedSubscription> subscriptions = new HashMap<>();
        private final Map<UUID, SyncChange> syncChanges = new HashMap<>();

        void putCategory(Long ownerId, V1Category category) {
            revision++;
            categories.put(category.id(), new SyncReadRepository.RevisionedCategory(revision, category));
        }

        UserRepository userRepository() {
            return new UserRepository() {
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
                public User save(User user) {
                    return user;
                }
            };
        }

        UserCategoryRepository categoryRepository() {
            return new UserCategoryRepository() {
                @Override
                public void saveAll(List<UserCategory> list) {
                    for (UserCategory c : list) {
                        save(c);
                    }
                }

                @Override
                public List<UserCategory> findByOwnerId(Long ownerId) {
                    return categories.values().stream()
                            .map(r -> r.record().toUserCategory(ownerId))
                            .toList();
                }

                @Override
                public Optional<UserCategory> findByOwnerIdAndId(Long ownerId, String id) {
                    SyncReadRepository.RevisionedCategory found = categories.get(id);
                    return found == null ? Optional.empty() : Optional.of(found.record().toUserCategory(ownerId));
                }

                @Override
                public UserCategory save(UserCategory category) {
                    putCategory(category.ownerId(), category.toV1Category());
                    return category;
                }
            };
        }

        TransactionRepository transactionRepository() {
            return new TransactionRepository() {
                @Override
                public Transaction save(Transaction transaction) {
                    revision++;
                    V1Expense exp = new V1Expense(
                            transaction.getExternalId(),
                            transaction.getDescription(),
                            transaction.getAmountCents(),
                            transaction.getCurrency(),
                            transaction.getCategoryId(),
                            transaction.getDay(),
                            transaction.isDeleted(),
                            transaction.getUpdatedAt()
                    );
                    expenses.put(exp.id(), new SyncReadRepository.RevisionedExpense(revision, exp));
                    return transaction;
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
                    return null;
                }

                @Override
                public Optional<Transaction> findByOwnerIdAndExternalId(Long ownerId, UUID externalId) {
                    return Optional.empty();
                }

                @Override
                public List<Transaction> findV1Expenses(Long ownerId, LocalDate from, LocalDate to, Optional<String> categoryId) {
                    return List.of();
                }
            };
        }

        UserSubscriptionRepository subscriptionRepository() {
            return new UserSubscriptionRepository() {
                @Override
                public List<V1Subscription> findActiveByOwnerId(Long ownerId) {
                    return List.of();
                }

                @Override
                public Optional<V1Subscription> findByOwnerIdAndId(Long ownerId, UUID id) {
                    SyncReadRepository.RevisionedSubscription found = subscriptions.get(id);
                    return found == null ? Optional.empty() : Optional.of(found.record());
                }

                @Override
                public V1Subscription save(Long ownerId, V1Subscription subscription) {
                    revision++;
                    subscriptions.put(subscription.id(), new SyncReadRepository.RevisionedSubscription(revision, subscription));
                    return subscription;
                }
            };
        }

        ExpenseChangeLogRepository expenseChangeLogRepository() {
            return (ExpenseChangeLogEntry entry) -> {
            };
        }

        RecordChangeLogRepository recordChangeLogRepository() {
            return new RecordChangeLogRepository() {
                @Override
                public void saveCategoryChange(Long ownerId, String outcome, V1Category record, Instant loggedAt) {
                }

                @Override
                public void saveSubscriptionChange(Long ownerId, String outcome, V1Subscription record, Instant loggedAt) {
                }
            };
        }

        SyncChangeRepository syncChangeRepository() {
            return new SyncChangeRepository() {
                @Override
                public List<SyncChange> findByOwnerIdAndChangeIdIn(Long ownerId, Collection<UUID> changeIds) {
                    List<SyncChange> found = new ArrayList<>();
                    for (UUID id : changeIds) {
                        SyncChange change = syncChanges.get(id);
                        if (change != null) {
                            found.add(change);
                        }
                    }
                    return found;
                }

                @Override
                public void saveAll(List<SyncChange> changes) {
                    for (SyncChange change : changes) {
                        syncChanges.put(change.changeId(), change);
                    }
                }
            };
        }

        SyncBatchRepository syncBatchRepository() {
            return new SyncBatchRepository() {
                @Override
                public Map<String, UserCategory> findCategoriesByIds(Long ownerId, Collection<String> ids) {
                    Map<String, UserCategory> found = new HashMap<>();
                    for (String id : ids) {
                        SyncReadRepository.RevisionedCategory cat = categories.get(id);
                        if (cat != null) {
                            found.put(id, cat.record().toUserCategory(ownerId));
                        }
                    }
                    return found;
                }

                @Override
                public Map<UUID, Transaction> findExpensesByExternalIds(Long ownerId, Collection<UUID> externalIds) {
                    return Map.of();
                }

                @Override
                public Map<UUID, V1Subscription> findSubscriptionsByIds(Long ownerId, Collection<UUID> ids) {
                    Map<UUID, V1Subscription> found = new HashMap<>();
                    for (UUID id : ids) {
                        SyncReadRepository.RevisionedSubscription sub = subscriptions.get(id);
                        if (sub != null) {
                            found.put(id, sub.record());
                        }
                    }
                    return found;
                }

                @Override
                public void applyBatch(Long ownerId, BatchWrite write) {
                    for (UserCategory c : write.categoriesToInsert()) {
                        putCategory(ownerId, c.toV1Category());
                    }
                    for (UserCategory c : write.categoriesToUpdate()) {
                        putCategory(ownerId, c.toV1Category());
                    }
                    for (Transaction t : write.expensesToInsert()) {
                        transactionRepository().save(t);
                    }
                    for (Transaction t : write.expensesToUpdate()) {
                        transactionRepository().save(t);
                    }
                    for (V1Subscription s : write.subscriptionsToInsert()) {
                        subscriptionRepository().save(ownerId, s);
                    }
                    for (V1Subscription s : write.subscriptionsToUpdate()) {
                        subscriptionRepository().save(ownerId, s);
                    }
                }
            };
        }

        SyncReadRepository syncReadRepository() {
            return new SyncReadRepository() {
                @Override
                public void flush() {
                }

                @Override
                public long readOwnerRevision(Long ownerId) {
                    return revision;
                }

                @Override
                public List<RevisionedCategory> findCategoriesAfterRevision(Long ownerId, long cursor, int limit) {
                    return categories.values().stream()
                            .filter(c -> c.revision() > cursor)
                            .sorted(Comparator.comparingLong(RevisionedCategory::revision))
                            .limit(limit)
                            .toList();
                }

                @Override
                public List<RevisionedExpense> findExpensesAfterRevision(Long ownerId, long cursor, int limit) {
                    return expenses.values().stream()
                            .filter(e -> e.revision() > cursor)
                            .sorted(Comparator.comparingLong(RevisionedExpense::revision))
                            .limit(limit)
                            .toList();
                }

                @Override
                public List<RevisionedSubscription> findSubscriptionsAfterRevision(Long ownerId, long cursor, int limit) {
                    return subscriptions.values().stream()
                            .filter(s -> s.revision() > cursor)
                            .sorted(Comparator.comparingLong(RevisionedSubscription::revision))
                            .limit(limit)
                            .toList();
                }

                @Override
                public List<RevisionedCategory> findCategoriesByIds(Long ownerId, Collection<String> ids) {
                    return ids.stream()
                            .map(categories::get)
                            .filter(c -> c != null)
                            .sorted(Comparator.comparingLong(RevisionedCategory::revision))
                            .toList();
                }

                @Override
                public List<RevisionedExpense> findExpensesByIds(Long ownerId, Collection<UUID> ids) {
                    return ids.stream()
                            .map(expenses::get)
                            .filter(e -> e != null)
                            .sorted(Comparator.comparingLong(RevisionedExpense::revision))
                            .toList();
                }

                @Override
                public List<RevisionedSubscription> findSubscriptionsByIds(Long ownerId, Collection<UUID> ids) {
                    return ids.stream()
                            .map(subscriptions::get)
                            .filter(s -> s != null)
                            .sorted(Comparator.comparingLong(RevisionedSubscription::revision))
                            .toList();
                }
            };
        }
    }
}
