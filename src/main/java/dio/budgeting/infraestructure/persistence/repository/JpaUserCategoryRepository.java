package dio.budgeting.infraestructure.persistence.repository;

import dio.budgeting.domain.category.UserCategory;
import dio.budgeting.domain.category.UserCategoryRepository;
import dio.budgeting.infraestructure.persistence.entity.UserCategoryEntity;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public class JpaUserCategoryRepository implements UserCategoryRepository {
    private final UserCategoryEntityRepository repository;

    public JpaUserCategoryRepository(UserCategoryEntityRepository repository) {
        this.repository = repository;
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
}
