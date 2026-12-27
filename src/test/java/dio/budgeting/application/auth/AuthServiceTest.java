package dio.budgeting.application.auth;

import dio.budgeting.application.port.out.TransactionRunner;
import dio.budgeting.domain.user.User;
import dio.budgeting.domain.user.UserRepository;
import dio.budgeting.domain.user.UserRole;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AuthServiceTest {

    private static final TransactionRunner DIRECT_RUNNER = new TransactionRunner() {
        @Override
        public <T> T execute(Supplier<T> action) {
            return action.get();
        }

        @Override
        public <T> T executeReadOnly(Supplier<T> action) {
            return action.get();
        }
    };

    @Test
    void shouldReadCurrentWeeklyBudgetWithNormalizedEmail() {
        var repository = new FakeUserRepository();
        repository.userToFind = Optional.of(userWithBudget(new BigDecimal("12500.50")));
        var service = new AuthService(repository, DIRECT_RUNNER);

        BigDecimal amount = service.currentWeeklyBudget(" User@Example.COM ");

        assertThat(repository.emailToFind).isEqualTo("user@example.com");
        assertThat(amount).isEqualByComparingTo("12500.50");
    }

    @Test
    void shouldReturnNullWhenCurrentWeeklyBudgetIsUnset() {
        var repository = new FakeUserRepository();
        repository.userToFind = Optional.of(userWithBudget(null));
        var service = new AuthService(repository, DIRECT_RUNNER);

        BigDecimal amount = service.currentWeeklyBudget("user@example.com");

        assertThat(amount).isNull();
    }

    @Test
    void shouldUpdateWeeklyBudgetAndSaveExistingUserPreservingSub() {
        UUID sub = UUID.randomUUID();
        var repository = new FakeUserRepository();
        repository.userToFind = Optional.of(new User(1L, "user@example.com", "encoded-password", UserRole.USER, null, sub));
        var service = new AuthService(repository, DIRECT_RUNNER);

        BigDecimal amount = service.updateWeeklyBudget("USER@example.com", new BigDecimal("900.75"));

        assertThat(repository.emailToFind).isEqualTo("user@example.com");
        assertThat(repository.savedUser.id()).isEqualTo(1L);
        assertThat(repository.savedUser.email()).isEqualTo("user@example.com");
        assertThat(repository.savedUser.password()).isEqualTo("encoded-password");
        assertThat(repository.savedUser.role()).isEqualTo(UserRole.USER);
        assertThat(repository.savedUser.weeklyBudgetAmount()).isEqualByComparingTo("900.75");
        assertThat(repository.savedUser.sub()).isEqualTo(sub);
        assertThat(amount).isEqualByComparingTo("900.75");
    }

    @Test
    void shouldPersistNullWhenClearingWeeklyBudget() {
        var repository = new FakeUserRepository();
        repository.userToFind = Optional.of(userWithBudget(new BigDecimal("400.00")));
        var service = new AuthService(repository, DIRECT_RUNNER);

        BigDecimal amount = service.updateWeeklyBudget("user@example.com", null);

        assertThat(repository.savedUser.weeklyBudgetAmount()).isNull();
        assertThat(amount).isNull();
    }

    @Test
    void shouldFailWhenAuthenticatedUserCannotBeFound() {
        var repository = new FakeUserRepository();
        repository.userToFind = Optional.empty();
        var service = new AuthService(repository, DIRECT_RUNNER);

        assertThatThrownBy(() -> service.currentWeeklyBudget("missing@example.com"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Authenticated user not found");
    }

    private static User userWithBudget(BigDecimal amount) {
        return new User(1L, "user@example.com", "encoded-password", UserRole.USER, amount);
    }

    private static class FakeUserRepository implements UserRepository {
        private Optional<User> userToFind = Optional.empty();
        private String emailToFind;
        private User savedUser;

        @Override
        public Optional<User> findById(Long id) {
            return userToFind.filter(user -> user.id().equals(id));
        }

        @Override
        public Optional<User> findByEmail(String email) {
            emailToFind = email;
            return userToFind;
        }

        @Override
        public Optional<User> findBySub(UUID sub) {
            return userToFind.filter(user -> sub.equals(user.sub()));
        }

        @Override
        public User save(User user) {
            savedUser = user;
            return user;
        }
    }
}
