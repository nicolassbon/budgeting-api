package dio.budgeting.domain.category;

import java.util.List;
import java.util.Optional;

public interface UserCategoryRepository {
    void saveAll(List<UserCategory> categories);

    List<UserCategory> findByOwnerId(Long ownerId);

    Optional<UserCategory> findByOwnerIdAndId(Long ownerId, String id);

    UserCategory save(UserCategory category);

    default UserCategory insert(UserCategory category) {
        return save(category);
    }
}
