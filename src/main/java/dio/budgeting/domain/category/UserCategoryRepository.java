package dio.budgeting.domain.category;

import java.util.List;

public interface UserCategoryRepository {
    void saveAll(List<UserCategory> categories);

    List<UserCategory> findByOwnerId(Long ownerId);
}
