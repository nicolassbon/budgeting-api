package dio.budgeting.application.v1;

import dio.budgeting.application.port.in.V1SyncUseCase;
import dio.budgeting.application.port.out.TransactionRunner;
import dio.budgeting.domain.Transaction;
import dio.budgeting.domain.category.UserCategory;
import dio.budgeting.domain.category.V1Category;
import dio.budgeting.domain.expense.V1Expense;
import dio.budgeting.domain.subscription.V1Subscription;
import dio.budgeting.domain.sync.RecordApplyOutcome;
import dio.budgeting.domain.sync.SyncBatchRepository;
import dio.budgeting.domain.sync.SyncBatchRepository.BatchWrite;
import dio.budgeting.domain.sync.SyncChange;
import dio.budgeting.domain.sync.SyncChangeRepository;
import dio.budgeting.domain.sync.SyncChangeStatus;
import dio.budgeting.domain.sync.SyncReadRepository;
import dio.budgeting.domain.sync.SyncReadRepository.RevisionedCategory;
import dio.budgeting.domain.sync.SyncReadRepository.RevisionedExpense;
import dio.budgeting.domain.sync.SyncReadRepository.RevisionedSubscription;
import dio.budgeting.domain.sync.SyncRecordKind;
import dio.budgeting.domain.user.UserRepository;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public class V1SyncService implements V1SyncUseCase {

    public static final int PAGE_LIMIT = 500;

    private final UserRepository userRepository;
    private final V1RecordSyncService recordSyncService;
    private final SyncChangeRepository syncChangeRepository;
    private final SyncReadRepository syncReadRepository;
    private final SyncBatchRepository syncBatchRepository;
    private final TransactionRunner transactionRunner;

    public V1SyncService(UserRepository userRepository,
                         V1RecordSyncService recordSyncService,
                         SyncChangeRepository syncChangeRepository,
                         SyncReadRepository syncReadRepository,
                         SyncBatchRepository syncBatchRepository,
                         TransactionRunner transactionRunner) {
        this.userRepository = userRepository;
        this.recordSyncService = recordSyncService;
        this.syncChangeRepository = syncChangeRepository;
        this.syncReadRepository = syncReadRepository;
        this.syncBatchRepository = syncBatchRepository;
        this.transactionRunner = transactionRunner;
    }

    @Override
    public V1SyncResult sync(Long ownerId, long cursor, List<V1SyncChangeCommand> changes) {
        return transactionRunner.execute(() -> {
            userRepository.lockById(ownerId);

            long initialRevision = syncReadRepository.readOwnerRevision(ownerId);
            if (cursor > initialRevision) {
                throw new V1SyncCursorAheadException();
            }

            Map<UUID, SyncChange> seen = loadSeenChanges(ownerId, changes);
            V1RecordSyncService.BatchSession batch = openBatchSession(ownerId, changes, seen);

            List<V1SyncChangeResult> results = new ArrayList<>(changes.size());
            List<SyncChange> newSyncChanges = new ArrayList<>();
            Set<String> discardedCategoryIds = new LinkedHashSet<>();
            Set<UUID> discardedExpenseIds = new LinkedHashSet<>();
            Set<UUID> discardedSubscriptionIds = new LinkedHashSet<>();

            for (V1SyncChangeCommand command : changes) {
                SyncChange existing = seen.get(command.changeId());
                if (existing != null) {
                    results.add(new V1SyncChangeResult(existing.changeId(), existing.status(), existing.reason()));
                    if (existing.status() == SyncChangeStatus.DISCARDED) {
                        trackDiscardedWinner(existing, discardedCategoryIds, discardedExpenseIds, discardedSubscriptionIds);
                    }
                    continue;
                }

                SyncChange recorded = applyNewChange(
                        ownerId,
                        batch,
                        command,
                        discardedCategoryIds,
                        discardedExpenseIds,
                        discardedSubscriptionIds
                );
                seen.put(recorded.changeId(), recorded);
                newSyncChanges.add(recorded);
                results.add(new V1SyncChangeResult(recorded.changeId(), recorded.status(), recorded.reason()));
            }

            BatchWrite batchWrite = batch.toBatchWrite();
            if (!batchWrite.isEmpty()) {
                syncBatchRepository.applyBatch(ownerId, batchWrite);
            }
            syncChangeRepository.saveAll(newSyncChanges);
            syncReadRepository.flush();

            long ownerRevision = syncReadRepository.readOwnerRevision(ownerId);

            return buildPageResponse(
                    ownerId,
                    cursor,
                    ownerRevision,
                    results,
                    discardedCategoryIds,
                    discardedExpenseIds,
                    discardedSubscriptionIds
            );
        });
    }

    private V1RecordSyncService.BatchSession openBatchSession(Long ownerId,
                                                              List<V1SyncChangeCommand> changes,
                                                              Map<UUID, SyncChange> seen) {
        Set<String> categoryIds = new LinkedHashSet<>();
        Set<UUID> expenseIds = new LinkedHashSet<>();
        Set<UUID> subscriptionIds = new LinkedHashSet<>();

        for (V1SyncChangeCommand command : changes) {
            if (seen.containsKey(command.changeId())) {
                continue;
            }
            switch (command) {
                case V1SyncChangeCommand.InvalidChange ignored -> {
                }
                case V1SyncChangeCommand.CategoryChange cat -> categoryIds.add(cat.record().id());
                case V1SyncChangeCommand.ExpenseChange exp -> expenseIds.add(exp.record().id());
                case V1SyncChangeCommand.SubscriptionChange sub -> subscriptionIds.add(sub.record().id());
            }
        }

        Map<String, UserCategory> existingCategories = categoryIds.isEmpty()
                ? Map.of()
                : syncBatchRepository.findCategoriesByIds(ownerId, categoryIds);
        Map<UUID, Transaction> existingExpenses = expenseIds.isEmpty()
                ? Map.of()
                : syncBatchRepository.findExpensesByExternalIds(ownerId, expenseIds);
        Map<UUID, V1Subscription> existingSubscriptions = subscriptionIds.isEmpty()
                ? Map.of()
                : syncBatchRepository.findSubscriptionsByIds(ownerId, subscriptionIds);

        return recordSyncService.openBatch(ownerId, existingCategories, existingExpenses, existingSubscriptions);
    }

    private Map<UUID, SyncChange> loadSeenChanges(Long ownerId, List<V1SyncChangeCommand> changes) {
        if (changes.isEmpty()) {
            return new HashMap<>();
        }
        Set<UUID> changeIds = new LinkedHashSet<>(changes.size());
        for (V1SyncChangeCommand command : changes) {
            changeIds.add(command.changeId());
        }
        Map<UUID, SyncChange> seen = new HashMap<>(changeIds.size());
        for (SyncChange change : syncChangeRepository.findByOwnerIdAndChangeIdIn(ownerId, changeIds)) {
            seen.put(change.changeId(), change);
        }
        return seen;
    }

    private SyncChange applyNewChange(Long ownerId,
                                      V1RecordSyncService.BatchSession batch,
                                      V1SyncChangeCommand command,
                                      Set<String> discardedCategoryIds,
                                      Set<UUID> discardedExpenseIds,
                                      Set<UUID> discardedSubscriptionIds) {
        return switch (command) {
            case V1SyncChangeCommand.InvalidChange invalid -> new SyncChange(
                    ownerId,
                    invalid.changeId(),
                    invalid.kind(),
                    null,
                    SyncChangeStatus.REJECTED,
                    invalid.reason()
            );
            case V1SyncChangeCommand.CategoryChange cat -> {
                RecordApplyOutcome outcome = batch.applyCategory(cat.record());
                if (outcome == RecordApplyOutcome.DISCARDED) {
                    discardedCategoryIds.add(cat.record().id());
                    yield new SyncChange(ownerId, cat.changeId(), SyncRecordKind.CATEGORY, cat.record().id(), SyncChangeStatus.DISCARDED, null);
                }
                yield new SyncChange(ownerId, cat.changeId(), SyncRecordKind.CATEGORY, cat.record().id(), SyncChangeStatus.APPLIED, null);
            }
            case V1SyncChangeCommand.ExpenseChange exp -> {
                RecordApplyOutcome outcome = batch.applyExpense(exp.record());
                if (outcome == RecordApplyOutcome.DISCARDED) {
                    discardedExpenseIds.add(exp.record().id());
                    yield new SyncChange(ownerId, exp.changeId(), SyncRecordKind.EXPENSE, exp.record().id().toString(), SyncChangeStatus.DISCARDED, null);
                }
                yield new SyncChange(ownerId, exp.changeId(), SyncRecordKind.EXPENSE, exp.record().id().toString(), SyncChangeStatus.APPLIED, null);
            }
            case V1SyncChangeCommand.SubscriptionChange sub -> {
                RecordApplyOutcome outcome = batch.applySubscription(sub.record());
                if (outcome == RecordApplyOutcome.DISCARDED) {
                    discardedSubscriptionIds.add(sub.record().id());
                    yield new SyncChange(ownerId, sub.changeId(), SyncRecordKind.SUBSCRIPTION, sub.record().id().toString(), SyncChangeStatus.DISCARDED, null);
                }
                yield new SyncChange(ownerId, sub.changeId(), SyncRecordKind.SUBSCRIPTION, sub.record().id().toString(), SyncChangeStatus.APPLIED, null);
            }
        };
    }

    private static void trackDiscardedWinner(SyncChange existing,
                                             Set<String> discardedCategoryIds,
                                             Set<UUID> discardedExpenseIds,
                                             Set<UUID> discardedSubscriptionIds) {
        if (existing.kind() == null || existing.recordId() == null) {
            return;
        }
        switch (existing.kind()) {
            case CATEGORY -> discardedCategoryIds.add(existing.recordId());
            case EXPENSE -> discardedExpenseIds.add(UUID.fromString(existing.recordId()));
            case SUBSCRIPTION -> discardedSubscriptionIds.add(UUID.fromString(existing.recordId()));
        }
    }

    private V1SyncResult buildPageResponse(Long ownerId,
                                           long cursor,
                                           long ownerRevision,
                                           List<V1SyncChangeResult> results,
                                           Set<String> discardedCategoryIds,
                                           Set<UUID> discardedExpenseIds,
                                           Set<UUID> discardedSubscriptionIds) {
        List<V1Category> categories = new ArrayList<>();
        List<V1Expense> expenses = new ArrayList<>();
        List<V1Subscription> subscriptions = new ArrayList<>();
        Set<RecordKey> includedKeys = new HashSet<>();

        for (RevisionedCategory winner : syncReadRepository.findCategoriesByIds(ownerId, discardedCategoryIds)) {
            RecordKey key = new RecordKey(SyncRecordKind.CATEGORY, winner.record().id());
            if (includedKeys.add(key)) {
                categories.add(winner.record());
            }
        }
        for (RevisionedExpense winner : syncReadRepository.findExpensesByIds(ownerId, discardedExpenseIds)) {
            RecordKey key = new RecordKey(SyncRecordKind.EXPENSE, winner.record().id().toString());
            if (includedKeys.add(key)) {
                expenses.add(winner.record());
            }
        }
        for (RevisionedSubscription winner : syncReadRepository.findSubscriptionsByIds(ownerId, discardedSubscriptionIds)) {
            RecordKey key = new RecordKey(SyncRecordKind.SUBSCRIPTION, winner.record().id().toString());
            if (includedKeys.add(key)) {
                subscriptions.add(winner.record());
            }
        }

        int remainingSlots = PAGE_LIMIT - includedKeys.size();
        if (remainingSlots <= 0) {
            boolean hasMore = hasAnyRecordAfter(ownerId, cursor);
            long newCursor = hasMore ? cursor : ownerRevision;
            return new V1SyncResult(newCursor, hasMore, results, categories, expenses, subscriptions);
        }

        int fetchLimit = PAGE_LIMIT + 1;
        List<PageItem> pageCandidates = new ArrayList<>();
        for (RevisionedCategory c : syncReadRepository.findCategoriesAfterRevision(ownerId, cursor, fetchLimit)) {
            pageCandidates.add(new PageItem(c.revision(), new RecordKey(SyncRecordKind.CATEGORY, c.record().id()), c.record(), null, null));
        }
        for (RevisionedExpense e : syncReadRepository.findExpensesAfterRevision(ownerId, cursor, fetchLimit)) {
            pageCandidates.add(new PageItem(e.revision(), new RecordKey(SyncRecordKind.EXPENSE, e.record().id().toString()), null, e.record(), null));
        }
        for (RevisionedSubscription s : syncReadRepository.findSubscriptionsAfterRevision(ownerId, cursor, fetchLimit)) {
            pageCandidates.add(new PageItem(s.revision(), new RecordKey(SyncRecordKind.SUBSCRIPTION, s.record().id().toString()), null, null, s.record()));
        }
        pageCandidates.sort(Comparator.comparingLong(PageItem::revision));

        long lastTakenRevision = cursor;
        boolean hasMore = false;
        for (PageItem item : pageCandidates) {
            if (includedKeys.contains(item.key())) {
                lastTakenRevision = item.revision();
                continue;
            }
            if (remainingSlots > 0) {
                includedKeys.add(item.key());
                if (item.category() != null) {
                    categories.add(item.category());
                } else if (item.expense() != null) {
                    expenses.add(item.expense());
                } else if (item.subscription() != null) {
                    subscriptions.add(item.subscription());
                }
                remainingSlots--;
                lastTakenRevision = item.revision();
            } else {
                hasMore = true;
                break;
            }
        }

        long newCursor = hasMore ? lastTakenRevision : ownerRevision;
        return new V1SyncResult(newCursor, hasMore, results, categories, expenses, subscriptions);
    }

    private boolean hasAnyRecordAfter(Long ownerId, long cursor) {
        return !syncReadRepository.findCategoriesAfterRevision(ownerId, cursor, 1).isEmpty()
                || !syncReadRepository.findExpensesAfterRevision(ownerId, cursor, 1).isEmpty()
                || !syncReadRepository.findSubscriptionsAfterRevision(ownerId, cursor, 1).isEmpty();
    }

    private record RecordKey(SyncRecordKind kind, String id) {
    }

    private record PageItem(
            long revision,
            RecordKey key,
            V1Category category,
            V1Expense expense,
            V1Subscription subscription
    ) {
    }
}
