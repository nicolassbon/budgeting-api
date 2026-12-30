package dio.budgeting.domain.sync;

import dio.budgeting.domain.Transaction;
import dio.budgeting.domain.category.UserCategory;
import dio.budgeting.domain.category.V1Category;
import dio.budgeting.domain.expense.ExpenseChangeLogEntry;
import dio.budgeting.domain.subscription.V1Subscription;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public interface SyncBatchRepository {

    Map<String, UserCategory> findCategoriesByIds(Long ownerId, Collection<String> ids);

    Map<UUID, Transaction> findExpensesByExternalIds(Long ownerId, Collection<UUID> externalIds);

    Map<UUID, V1Subscription> findSubscriptionsByIds(Long ownerId, Collection<UUID> ids);

    void applyBatch(Long ownerId, BatchWrite write);

    record CategoryChangeLog(String outcome, V1Category record, Instant loggedAt) {
    }

    record SubscriptionChangeLog(String outcome, V1Subscription record, Instant loggedAt) {
    }

    record BatchWrite(
            List<UserCategory> categoriesToInsert,
            List<UserCategory> categoriesToUpdate,
            List<Transaction> expensesToInsert,
            List<Transaction> expensesToUpdate,
            List<V1Subscription> subscriptionsToInsert,
            List<V1Subscription> subscriptionsToUpdate,
            List<ExpenseChangeLogEntry> expenseChangeLogs,
            List<CategoryChangeLog> categoryChangeLogs,
            List<SubscriptionChangeLog> subscriptionChangeLogs
    ) {
        public boolean isEmpty() {
            return categoriesToInsert.isEmpty()
                    && categoriesToUpdate.isEmpty()
                    && expensesToInsert.isEmpty()
                    && expensesToUpdate.isEmpty()
                    && subscriptionsToInsert.isEmpty()
                    && subscriptionsToUpdate.isEmpty()
                    && expenseChangeLogs.isEmpty()
                    && categoryChangeLogs.isEmpty()
                    && subscriptionChangeLogs.isEmpty();
        }
    }
}
