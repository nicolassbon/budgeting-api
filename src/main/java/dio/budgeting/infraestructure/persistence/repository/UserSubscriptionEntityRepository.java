package dio.budgeting.infraestructure.persistence.repository;

import dio.budgeting.infraestructure.persistence.entity.UserSubscriptionEntity;
import dio.budgeting.infraestructure.persistence.entity.UserSubscriptionId;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface UserSubscriptionEntityRepository extends JpaRepository<UserSubscriptionEntity, UserSubscriptionId> {
    List<UserSubscriptionEntity> findByOwnerIdAndDeletedFalse(Long ownerId);
}
