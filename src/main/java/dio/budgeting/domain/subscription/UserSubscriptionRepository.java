package dio.budgeting.domain.subscription;

import java.util.List;

public interface UserSubscriptionRepository {
    List<V1Subscription> findActiveByOwnerId(Long ownerId);
}
