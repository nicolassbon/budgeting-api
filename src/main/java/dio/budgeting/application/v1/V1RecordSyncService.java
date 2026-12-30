package dio.budgeting.application.v1;

import dio.budgeting.domain.Transaction;
import dio.budgeting.domain.TransactionRepository;
import dio.budgeting.domain.category.UserCategory;
import dio.budgeting.domain.category.UserCategoryRepository;
import dio.budgeting.domain.category.V1Category;
import dio.budgeting.domain.expense.ExpenseChangeLogEntry;
import dio.budgeting.domain.expense.ExpenseChangeLogRepository;
import dio.budgeting.domain.expense.V1Expense;
import dio.budgeting.domain.subscription.UserSubscriptionRepository;
import dio.budgeting.domain.subscription.V1Subscription;
import dio.budgeting.domain.sync.RecordApplyOutcome;
import dio.budgeting.domain.sync.RecordChangeLogRepository;
import dio.budgeting.domain.sync.RecordConflictResolver;
import dio.budgeting.domain.sync.SyncBatchRepository.BatchWrite;
import dio.budgeting.domain.sync.SyncBatchRepository.CategoryChangeLog;
import dio.budgeting.domain.sync.SyncBatchRepository.SubscriptionChangeLog;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Applies validated v1 sync records for a single owner inside an already-open transaction.
 * <p>
 * The caller must already hold {@code UserRepository.lockById} for {@code ownerId} in that
 * transaction before invoking any method on this class: a row update whose trigger increments
 * {@code app_user.revision} without locking the owner first can deadlock with a concurrent
 * transaction that locked the owner before updating the same row.
 */
public class V1RecordSyncService {

    private final UserCategoryRepository userCategoryRepository;
    private final TransactionRepository transactionRepository;
    private final UserSubscriptionRepository userSubscriptionRepository;
    private final ExpenseChangeLogRepository expenseChangeLogRepository;
    private final RecordChangeLogRepository recordChangeLogRepository;
    private final Clock clock;

    public V1RecordSyncService(UserCategoryRepository userCategoryRepository,
                               TransactionRepository transactionRepository,
                               UserSubscriptionRepository userSubscriptionRepository,
                               ExpenseChangeLogRepository expenseChangeLogRepository,
                               RecordChangeLogRepository recordChangeLogRepository,
                               Clock clock) {
        this.userCategoryRepository = userCategoryRepository;
        this.transactionRepository = transactionRepository;
        this.userSubscriptionRepository = userSubscriptionRepository;
        this.expenseChangeLogRepository = expenseChangeLogRepository;
        this.recordChangeLogRepository = recordChangeLogRepository;
        this.clock = clock;
    }

    public RecordApplyOutcome applyCategory(Long ownerId, V1Category incoming) {
        Optional<UserCategory> existingOpt = userCategoryRepository.findByOwnerIdAndId(ownerId, incoming.id());
        CategoryResolution resolution = resolveCategory(ownerId, existingOpt.orElse(null), incoming);
        if (resolution.log() != null) {
            recordChangeLogRepository.saveCategoryChange(
                    ownerId,
                    resolution.log().outcome(),
                    resolution.log().record(),
                    resolution.log().loggedAt()
            );
        }
        if (resolution.toInsert() != null) {
            userCategoryRepository.insert(resolution.toInsert());
        } else if (resolution.toUpdate() != null) {
            userCategoryRepository.save(resolution.toUpdate());
        }
        return resolution.outcome();
    }

    public RecordApplyOutcome applyExpense(Long ownerId, V1Expense incoming) {
        Optional<Transaction> existingOpt = transactionRepository.findByOwnerIdAndExternalId(ownerId, incoming.id());
        ExpenseResolution resolution = resolveExpense(ownerId, existingOpt.orElse(null), incoming);
        if (resolution.log() != null) {
            expenseChangeLogRepository.save(resolution.log());
        }
        if (resolution.toInsert() != null) {
            transactionRepository.save(resolution.toInsert());
        } else if (resolution.toUpdate() != null) {
            transactionRepository.save(resolution.toUpdate());
        }
        return resolution.outcome();
    }

    public RecordApplyOutcome applySubscription(Long ownerId, V1Subscription incoming) {
        Optional<V1Subscription> existingOpt = userSubscriptionRepository.findByOwnerIdAndId(ownerId, incoming.id());
        SubscriptionResolution resolution = resolveSubscription(existingOpt.orElse(null), incoming);
        if (resolution.log() != null) {
            recordChangeLogRepository.saveSubscriptionChange(
                    ownerId,
                    resolution.log().outcome(),
                    resolution.log().record(),
                    resolution.log().loggedAt()
            );
        }
        if (resolution.toInsert() != null) {
            userSubscriptionRepository.insert(ownerId, resolution.toInsert());
        } else if (resolution.toUpdate() != null) {
            userSubscriptionRepository.save(ownerId, resolution.toUpdate());
        }
        return resolution.outcome();
    }

    public BatchSession openBatch(Long ownerId,
                                  Map<String, UserCategory> existingCategories,
                                  Map<UUID, Transaction> existingExpenses,
                                  Map<UUID, V1Subscription> existingSubscriptions) {
        return new BatchSession(ownerId, existingCategories, existingExpenses, existingSubscriptions);
    }

    private CategoryResolution resolveCategory(Long ownerId, UserCategory stored, V1Category incoming) {
        long clampedUpdatedAt = Math.min(incoming.updatedAt(), clock.millis());
        V1Category toStore = incoming.withUpdatedAt(clampedUpdatedAt);

        if (stored == null) {
            return new CategoryResolution(RecordApplyOutcome.APPLIED, toStore.toUserCategory(ownerId), null, null);
        }

        boolean incomingWins = RecordConflictResolver.incomingWins(
                stored.deleted(),
                stored.updatedAt(),
                incoming.deleted(),
                incoming.updatedAt()
        );
        Instant loggedAt = clock.instant();
        if (incomingWins) {
            return new CategoryResolution(
                    RecordApplyOutcome.APPLIED,
                    null,
                    toStore.toUserCategory(ownerId),
                    new CategoryChangeLog("replaced", stored.toV1Category(), loggedAt)
            );
        }

        return new CategoryResolution(
                RecordApplyOutcome.DISCARDED,
                null,
                null,
                new CategoryChangeLog("discarded", incoming, loggedAt)
        );
    }

    private ExpenseResolution resolveExpense(Long ownerId, Transaction stored, V1Expense incoming) {
        long clampedUpdatedAt = Math.min(incoming.updatedAt(), clock.millis());
        V1Expense toStore = incoming.withUpdatedAt(clampedUpdatedAt);

        if (stored == null) {
            Transaction created = V1ExpenseService.toNewTransaction(ownerId, toStore, incoming.updatedAt());
            return new ExpenseResolution(RecordApplyOutcome.APPLIED, created, null, null);
        }

        boolean incomingWins = RecordConflictResolver.incomingWins(
                stored.isDeleted(),
                stored.getUpdatedAt(),
                incoming.deleted(),
                incoming.updatedAt()
        );
        Instant loggedAt = clock.instant();
        if (incomingWins) {
            Transaction updated = V1ExpenseService.toUpdatedTransaction(ownerId, stored, toStore, incoming.updatedAt());
            return new ExpenseResolution(
                    RecordApplyOutcome.APPLIED,
                    null,
                    updated,
                    V1ExpenseService.replacedLogEntry(ownerId, stored, loggedAt)
            );
        }

        return new ExpenseResolution(
                RecordApplyOutcome.DISCARDED,
                null,
                null,
                V1ExpenseService.discardedLogEntry(ownerId, incoming, loggedAt)
        );
    }

    private SubscriptionResolution resolveSubscription(V1Subscription stored, V1Subscription incoming) {
        long clampedUpdatedAt = Math.min(incoming.updatedAt(), clock.millis());
        V1Subscription toStore = incoming.withUpdatedAt(clampedUpdatedAt);

        if (stored == null) {
            return new SubscriptionResolution(RecordApplyOutcome.APPLIED, toStore, null, null);
        }

        boolean incomingWins = RecordConflictResolver.incomingWins(
                stored.deleted(),
                stored.ended(),
                stored.updatedAt(),
                incoming.deleted(),
                incoming.ended(),
                incoming.updatedAt()
        );
        Instant loggedAt = clock.instant();
        if (incomingWins) {
            return new SubscriptionResolution(
                    RecordApplyOutcome.APPLIED,
                    null,
                    toStore,
                    new SubscriptionChangeLog("replaced", stored, loggedAt)
            );
        }

        return new SubscriptionResolution(
                RecordApplyOutcome.DISCARDED,
                null,
                null,
                new SubscriptionChangeLog("discarded", incoming, loggedAt)
        );
    }

    public final class BatchSession {
        private final Long ownerId;
        private final Map<String, UserCategory> currentCategories;
        private final Map<UUID, Transaction> currentExpenses;
        private final Map<UUID, V1Subscription> currentSubscriptions;
        private final Map<String, UserCategory> categoriesToInsert = new LinkedHashMap<>();
        private final Map<String, UserCategory> categoriesToUpdate = new LinkedHashMap<>();
        private final Map<UUID, Transaction> expensesToInsert = new LinkedHashMap<>();
        private final Map<UUID, Transaction> expensesToUpdate = new LinkedHashMap<>();
        private final Map<UUID, V1Subscription> subscriptionsToInsert = new LinkedHashMap<>();
        private final Map<UUID, V1Subscription> subscriptionsToUpdate = new LinkedHashMap<>();
        private final List<ExpenseChangeLogEntry> expenseChangeLogs = new ArrayList<>();
        private final List<CategoryChangeLog> categoryChangeLogs = new ArrayList<>();
        private final List<SubscriptionChangeLog> subscriptionChangeLogs = new ArrayList<>();

        private BatchSession(Long ownerId,
                             Map<String, UserCategory> existingCategories,
                             Map<UUID, Transaction> existingExpenses,
                             Map<UUID, V1Subscription> existingSubscriptions) {
            this.ownerId = ownerId;
            this.currentCategories = new HashMap<>(existingCategories);
            this.currentExpenses = new HashMap<>(existingExpenses);
            this.currentSubscriptions = new HashMap<>(existingSubscriptions);
        }

        public RecordApplyOutcome applyCategory(V1Category incoming) {
            UserCategory stored = currentCategories.get(incoming.id());
            CategoryResolution resolution = resolveCategory(ownerId, stored, incoming);
            if (resolution.log() != null) {
                categoryChangeLogs.add(resolution.log());
            }
            if (resolution.toInsert() != null) {
                currentCategories.put(incoming.id(), resolution.toInsert());
                categoriesToInsert.put(incoming.id(), resolution.toInsert());
            } else if (resolution.toUpdate() != null) {
                currentCategories.put(incoming.id(), resolution.toUpdate());
                if (categoriesToInsert.containsKey(incoming.id())) {
                    categoriesToInsert.put(incoming.id(), resolution.toUpdate());
                } else {
                    categoriesToUpdate.put(incoming.id(), resolution.toUpdate());
                }
            }
            return resolution.outcome();
        }

        public RecordApplyOutcome applyExpense(V1Expense incoming) {
            Transaction stored = currentExpenses.get(incoming.id());
            ExpenseResolution resolution = resolveExpense(ownerId, stored, incoming);
            if (resolution.log() != null) {
                expenseChangeLogs.add(resolution.log());
            }
            if (resolution.toInsert() != null) {
                currentExpenses.put(incoming.id(), resolution.toInsert());
                expensesToInsert.put(incoming.id(), resolution.toInsert());
            } else if (resolution.toUpdate() != null) {
                currentExpenses.put(incoming.id(), resolution.toUpdate());
                if (expensesToInsert.containsKey(incoming.id())) {
                    expensesToInsert.put(incoming.id(), resolution.toUpdate());
                } else {
                    expensesToUpdate.put(incoming.id(), resolution.toUpdate());
                }
            }
            return resolution.outcome();
        }

        public RecordApplyOutcome applySubscription(V1Subscription incoming) {
            V1Subscription stored = currentSubscriptions.get(incoming.id());
            SubscriptionResolution resolution = resolveSubscription(stored, incoming);
            if (resolution.log() != null) {
                subscriptionChangeLogs.add(resolution.log());
            }
            if (resolution.toInsert() != null) {
                currentSubscriptions.put(incoming.id(), resolution.toInsert());
                subscriptionsToInsert.put(incoming.id(), resolution.toInsert());
            } else if (resolution.toUpdate() != null) {
                currentSubscriptions.put(incoming.id(), resolution.toUpdate());
                if (subscriptionsToInsert.containsKey(incoming.id())) {
                    subscriptionsToInsert.put(incoming.id(), resolution.toUpdate());
                } else {
                    subscriptionsToUpdate.put(incoming.id(), resolution.toUpdate());
                }
            }
            return resolution.outcome();
        }

        public BatchWrite toBatchWrite() {
            return new BatchWrite(
                    List.copyOf(categoriesToInsert.values()),
                    List.copyOf(categoriesToUpdate.values()),
                    List.copyOf(expensesToInsert.values()),
                    List.copyOf(expensesToUpdate.values()),
                    List.copyOf(subscriptionsToInsert.values()),
                    List.copyOf(subscriptionsToUpdate.values()),
                    List.copyOf(expenseChangeLogs),
                    List.copyOf(categoryChangeLogs),
                    List.copyOf(subscriptionChangeLogs)
            );
        }
    }

    private record CategoryResolution(
            RecordApplyOutcome outcome,
            UserCategory toInsert,
            UserCategory toUpdate,
            CategoryChangeLog log
    ) {
    }

    private record ExpenseResolution(
            RecordApplyOutcome outcome,
            Transaction toInsert,
            Transaction toUpdate,
            ExpenseChangeLogEntry log
    ) {
    }

    private record SubscriptionResolution(
            RecordApplyOutcome outcome,
            V1Subscription toInsert,
            V1Subscription toUpdate,
            SubscriptionChangeLog log
    ) {
    }
}
