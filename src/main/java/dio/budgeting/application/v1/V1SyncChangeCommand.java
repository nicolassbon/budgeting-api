package dio.budgeting.application.v1;

import dio.budgeting.domain.category.V1Category;
import dio.budgeting.domain.expense.V1Expense;
import dio.budgeting.domain.subscription.V1Subscription;
import dio.budgeting.domain.sync.SyncRecordKind;

import java.util.UUID;

public sealed interface V1SyncChangeCommand {
    UUID changeId();

    record CategoryChange(UUID changeId, V1Category record) implements V1SyncChangeCommand {
    }

    record ExpenseChange(UUID changeId, V1Expense record) implements V1SyncChangeCommand {
    }

    record SubscriptionChange(UUID changeId, V1Subscription record) implements V1SyncChangeCommand {
    }

    record InvalidChange(UUID changeId, SyncRecordKind kind, String reason) implements V1SyncChangeCommand {
    }
}
