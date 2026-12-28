package dio.budgeting.domain.sync;

import dio.budgeting.domain.category.V1Category;
import dio.budgeting.domain.expense.V1Expense;
import dio.budgeting.domain.subscription.V1Subscription;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface SyncReadRepository {
    void flush();

    long readOwnerRevision(Long ownerId);

    List<RevisionedCategory> findCategoriesAfterRevision(Long ownerId, long cursor, int limit);

    List<RevisionedExpense> findExpensesAfterRevision(Long ownerId, long cursor, int limit);

    List<RevisionedSubscription> findSubscriptionsAfterRevision(Long ownerId, long cursor, int limit);

    List<RevisionedCategory> findCategoriesByIds(Long ownerId, Collection<String> ids);

    List<RevisionedExpense> findExpensesByIds(Long ownerId, Collection<UUID> ids);

    List<RevisionedSubscription> findSubscriptionsByIds(Long ownerId, Collection<UUID> ids);

    record RevisionedCategory(long revision, V1Category record) {
    }

    record RevisionedExpense(long revision, V1Expense record) {
    }

    record RevisionedSubscription(long revision, V1Subscription record) {
    }
}
