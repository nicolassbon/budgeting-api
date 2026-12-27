package dio.budgeting.application.auth;

import dio.budgeting.TestUsers;
import dio.budgeting.application.port.in.AuthUseCase;
import dio.budgeting.application.port.out.PasswordHasher;
import dio.budgeting.application.port.out.TransactionRunner;
import dio.budgeting.domain.user.User;
import dio.budgeting.domain.user.UserRepository;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AuthUseCaseTest {

    private static final PasswordHasher FAKE_HASHER = raw -> "hashed:" + raw;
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
    void shouldReturnCurrentUserWithNormalizedEmail() {
        var repository = new InMemoryUserRepository();
        AuthUseCase useCase = new AuthService(repository, DIRECT_RUNNER);
        TestUsers.create(repository, FAKE_HASHER, "  User@Example.COM ", "secret");

        AuthenticatedUser current = useCase.currentUser("  USER@Example.com ");

        assertThat(current.id()).isEqualTo(1L);
        assertThat(current.email()).isEqualTo("user@example.com");
        assertThat(current.role()).isEqualTo("USER");
    }

    @Test
    void shouldRejectBlankEmail() {
        var repository = new InMemoryUserRepository();
        AuthUseCase useCase = new AuthService(repository, DIRECT_RUNNER);

        assertThatThrownBy(() -> useCase.currentUser("   "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Email must not be blank");
    }

    private static final class InMemoryUserRepository implements UserRepository {
        private final Map<String, User> byEmail = new HashMap<>();
        private long nextId = 1L;

        @Override
        public Optional<User> findById(Long id) {
            return byEmail.values().stream().filter(user -> user.id().equals(id)).findFirst();
        }

        @Override
        public Optional<User> findByEmail(String email) {
            return Optional.ofNullable(byEmail.get(email));
        }

        @Override
        public Optional<User> findBySub(UUID sub) {
            return byEmail.values().stream().filter(user -> sub.equals(user.sub())).findFirst();
        }

        @Override
        public User save(User user) {
            User saved = user.id() == null
                    ? new User(nextId++, user.email(), user.password(), user.role(), user.weeklyBudgetAmount(), user.sub())
                    : user;
            byEmail.put(saved.email(), saved);
            return saved;
        }
    }
}
