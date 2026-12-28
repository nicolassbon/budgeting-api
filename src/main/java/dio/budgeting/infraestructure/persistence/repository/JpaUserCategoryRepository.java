package dio.budgeting.infraestructure.persistence.repository;

import dio.budgeting.domain.category.UserCategory;
import dio.budgeting.domain.category.UserCategoryRepository;
import dio.budgeting.infraestructure.persistence.entity.UserCategoryEntity;
import dio.budgeting.infraestructure.persistence.entity.UserCategoryId;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public class JpaUserCategoryRepository implements UserCategoryRepository {
    private final UserCategoryEntityRepository repository;
    private final EntityManager entityManager;

    public JpaUserCategoryRepository(UserCategoryEntityRepository repository, EntityManager entityManager) {
        this.repository = repository;
        this.entityManager = entityManager;
    }

    @Override
    public void saveAll(List<UserCategory> categories) {
        List<UserCategoryEntity> entities = categories.stream()
                .map(UserCategoryEntity::from)
                .toList();
        repository.saveAll(entities);
    }

    @Override
    public List<UserCategory> findByOwnerId(Long ownerId) {
        return repository.findByOwnerId(ownerId).stream()
                .map(UserCategoryEntity::toDomain)
                .toList();
    }

    @Override
    public Optional<UserCategory> findByOwnerIdAndId(Long ownerId, String id) {
        return repository.findById(new UserCategoryId(ownerId, id))
                .map(UserCategoryEntity::toDomain);
    }

    @Override
    public UserCategory save(UserCategory category) {
        return repository.save(UserCategoryEntity.from(category)).toDomain();
    }

    @Override
    public UserCategory insert(UserCategory category) {
        UserCategoryEntity entity = UserCategoryEntity.from(category);
        entityManager.persist(entity);
        return entity.toDomain();
    }
}
