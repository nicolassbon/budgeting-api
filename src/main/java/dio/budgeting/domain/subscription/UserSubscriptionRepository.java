package dio.budgeting.domain.subscription;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface UserSubscriptionRepository {
    List<V1Subscription> findActiveByOwnerId(Long ownerId);

    Optional<V1Subscription> findByOwnerIdAndId(Long ownerId, UUID id);

    V1Subscription save(Long ownerId, V1Subscription subscription);

    default V1Subscription insert(Long ownerId, V1Subscription subscription) {
        return save(ownerId, subscription);
    }
}
