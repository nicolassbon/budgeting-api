package dio.budgeting.domain.user;

import java.util.Optional;
import java.util.UUID;

public interface UserRepository {
    Optional<User> findById(Long id);

    Optional<User> findByEmail(String email);

    Optional<User> findBySub(UUID sub);

    default void lockById(Long id) {
    }

    User save(User user);
}
