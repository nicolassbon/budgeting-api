package dio.budgeting.application.v1;

import dio.budgeting.domain.category.V1Category;
import dio.budgeting.domain.expense.V1Expense;
import dio.budgeting.domain.subscription.V1Subscription;

import java.util.List;

public record V1SyncResult(
        long cursor,
        boolean hasMore,
        List<V1SyncChangeResult> results,
        List<V1Category> categories,
        List<V1Expense> expenses,
        List<V1Subscription> subscriptions
) {
}
