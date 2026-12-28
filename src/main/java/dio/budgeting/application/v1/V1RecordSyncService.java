package dio.budgeting.application.v1;

import dio.budgeting.domain.Transaction;
import dio.budgeting.domain.TransactionRepository;
import dio.budgeting.domain.category.UserCategory;
import dio.budgeting.domain.category.UserCategoryRepository;
import dio.budgeting.domain.category.V1Category;
import dio.budgeting.domain.expense.ExpenseChangeLogRepository;
import dio.budgeting.domain.expense.V1Expense;
import dio.budgeting.domain.subscription.UserSubscriptionRepository;
import dio.budgeting.domain.subscription.V1Subscription;
import dio.budgeting.domain.sync.RecordApplyOutcome;
import dio.budgeting.domain.sync.RecordChangeLogRepository;
import dio.budgeting.domain.sync.RecordConflictResolver;

import java.time.Clock;
import java.util.Optional;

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
        long clampedUpdatedAt = Math.min(incoming.updatedAt(), clock.millis());
        V1Category toStore = incoming.withUpdatedAt(clampedUpdatedAt);

        if (existingOpt.isEmpty()) {
            userCategoryRepository.insert(toStore.toUserCategory(ownerId));
            return RecordApplyOutcome.APPLIED;
        }

        UserCategory stored = existingOpt.get();
        boolean incomingWins = RecordConflictResolver.incomingWins(
                stored.deleted(),
                stored.updatedAt(),
                incoming.deleted(),
                incoming.updatedAt()
        );
        if (incomingWins) {
            recordChangeLogRepository.saveCategoryChange(ownerId, "replaced", stored.toV1Category(), clock.instant());
            userCategoryRepository.save(toStore.toUserCategory(ownerId));
            return RecordApplyOutcome.APPLIED;
        }

        recordChangeLogRepository.saveCategoryChange(ownerId, "discarded", incoming, clock.instant());
        return RecordApplyOutcome.DISCARDED;
    }

    public RecordApplyOutcome applyExpense(Long ownerId, V1Expense incoming) {
        Optional<Transaction> existingOpt = transactionRepository.findByOwnerIdAndExternalId(ownerId, incoming.id());
        long clampedUpdatedAt = Math.min(incoming.updatedAt(), clock.millis());
        V1Expense toStore = incoming.withUpdatedAt(clampedUpdatedAt);

        if (existingOpt.isEmpty()) {
            transactionRepository.save(V1ExpenseService.toNewTransaction(ownerId, toStore, incoming.updatedAt()));
            return RecordApplyOutcome.APPLIED;
        }

        Transaction stored = existingOpt.get();
        boolean incomingWins = RecordConflictResolver.incomingWins(
                stored.isDeleted(),
                stored.getUpdatedAt(),
                incoming.deleted(),
                incoming.updatedAt()
        );
        if (incomingWins) {
            expenseChangeLogRepository.save(V1ExpenseService.replacedLogEntry(ownerId, stored, clock.instant()));
            transactionRepository.save(V1ExpenseService.toUpdatedTransaction(ownerId, stored, toStore, incoming.updatedAt()));
            return RecordApplyOutcome.APPLIED;
        }

        expenseChangeLogRepository.save(V1ExpenseService.discardedLogEntry(ownerId, incoming, clock.instant()));
        return RecordApplyOutcome.DISCARDED;
    }

    public RecordApplyOutcome applySubscription(Long ownerId, V1Subscription incoming) {
        Optional<V1Subscription> existingOpt = userSubscriptionRepository.findByOwnerIdAndId(ownerId, incoming.id());
        long clampedUpdatedAt = Math.min(incoming.updatedAt(), clock.millis());
        V1Subscription toStore = incoming.withUpdatedAt(clampedUpdatedAt);

        if (existingOpt.isEmpty()) {
            userSubscriptionRepository.insert(ownerId, toStore);
            return RecordApplyOutcome.APPLIED;
        }

        V1Subscription stored = existingOpt.get();
        boolean incomingWins = RecordConflictResolver.incomingWins(
                stored.deleted(),
                stored.ended(),
                stored.updatedAt(),
                incoming.deleted(),
                incoming.ended(),
                incoming.updatedAt()
        );
        if (incomingWins) {
            recordChangeLogRepository.saveSubscriptionChange(ownerId, "replaced", stored, clock.instant());
            userSubscriptionRepository.save(ownerId, toStore);
            return RecordApplyOutcome.APPLIED;
        }

        recordChangeLogRepository.saveSubscriptionChange(ownerId, "discarded", incoming, clock.instant());
        return RecordApplyOutcome.DISCARDED;
    }
}
