package dio.budgeting.domain.sync;

import dio.budgeting.domain.category.V1Category;
import dio.budgeting.domain.subscription.V1Subscription;

import java.time.Instant;

public interface RecordChangeLogRepository {
    void saveCategoryChange(Long ownerId, String outcome, V1Category record, Instant loggedAt);

    void saveSubscriptionChange(Long ownerId, String outcome, V1Subscription record, Instant loggedAt);
}
