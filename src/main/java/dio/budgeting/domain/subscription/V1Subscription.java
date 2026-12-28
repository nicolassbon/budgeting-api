package dio.budgeting.domain.subscription;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record V1Subscription(
        UUID id,
        String name,
        String service,
        String account,
        String note,
        List<SubscriptionPlan> plans,
        LocalDate created,
        boolean ended,
        boolean deleted,
        long updatedAt
) {
    public V1Subscription {
        plans = List.copyOf(plans);
    }

    public V1Subscription withUpdatedAt(long updatedAt) {
        return new V1Subscription(id, name, service, account, note, plans, created, ended, deleted, updatedAt);
    }
}
