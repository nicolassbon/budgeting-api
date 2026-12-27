package dio.budgeting.infraestructure.persistence.repository;

import dio.budgeting.infraestructure.persistence.entity.UserCategoryEntity;
import dio.budgeting.infraestructure.persistence.entity.UserCategoryId;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface UserCategoryEntityRepository extends JpaRepository<UserCategoryEntity, UserCategoryId> {
    List<UserCategoryEntity> findByOwnerId(Long ownerId);
}
