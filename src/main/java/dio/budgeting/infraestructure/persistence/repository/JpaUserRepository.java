package dio.budgeting.infraestructure.persistence.repository;

import dio.budgeting.domain.user.User;
import dio.budgeting.domain.user.UserAlreadyExistsException;
import dio.budgeting.domain.user.UserRepository;
import dio.budgeting.infraestructure.persistence.entity.UserEntity;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Repository;

import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Repository
public class JpaUserRepository implements UserRepository {

    private static final String PG_UNIQUE_VIOLATION = "23505";
    private static final Set<String> UNIQUE_IDENTITY_CONSTRAINTS = Set.of(
            "app_user_email_key",
            "uq_app_user_sub"
    );

    private final UserEntityRepository userEntityRepository;

    public JpaUserRepository(UserEntityRepository userEntityRepository) {
        this.userEntityRepository = userEntityRepository;
    }

    @Override
    public Optional<User> findById(Long id) {
        return userEntityRepository.findById(id).map(UserEntity::toDomain);
    }

    @Override
    public Optional<User> findByEmail(String email) {
        return userEntityRepository.findByEmail(email).map(UserEntity::toDomain);
    }

    @Override
    public Optional<User> findBySub(UUID sub) {
        return userEntityRepository.findBySub(sub).map(UserEntity::toDomain);
    }

    @Override
    public void lockById(Long id) {
        userEntityRepository.findByIdForUpdate(id);
    }

    @Override
    public User save(User user) {
        try {
            return userEntityRepository.saveAndFlush(UserEntity.from(user)).toDomain();
        } catch (DataIntegrityViolationException ex) {
            if (isEmailOrSubUniqueViolation(ex)) {
                throw new UserAlreadyExistsException(ex);
            }
            throw ex;
        }
    }

    private static boolean isEmailOrSubUniqueViolation(Throwable throwable) {
        Throwable current = throwable;
        while (current != null) {
            if (current instanceof ConstraintViolationException cve) {
                String sqlState = cve.getSQLState();
                String constraintName = cve.getConstraintName();
                if (PG_UNIQUE_VIOLATION.equals(sqlState)
                        && constraintName != null
                        && UNIQUE_IDENTITY_CONSTRAINTS.contains(constraintName.toLowerCase(Locale.ROOT))) {
                    return true;
                }
            }
            current = current.getCause();
        }
        return false;
    }
}
