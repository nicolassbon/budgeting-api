package dio.budgeting.application.auth;

import dio.budgeting.application.port.in.AuthUseCase;
import dio.budgeting.application.port.out.PasswordHasher;
import dio.budgeting.application.port.out.TransactionRunner;
import dio.budgeting.domain.user.User;
import dio.budgeting.domain.user.UserRepository;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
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
    void shouldRegisterUserWithNormalizedEmailAndEncodedPassword() {
        var repository = new InMemoryUserRepository();
        AuthUseCase useCase = new AuthService(repository, FAKE_HASHER, DIRECT_RUNNER);

        AuthenticatedUser created = useCase.register("  User@Example.COM ", "plain-secret");

        assertThat(created.id()).isEqualTo(1L);
        assertThat(created.email()).isEqualTo("user@example.com");
        assertThat(created.role()).isEqualTo("USER");
        assertThat(repository.findByEmail("user@example.com"))
                .isPresent()
                .get()
                .extracting(User::password)
                .isEqualTo("hashed:plain-secret");
    }

    @Test
    void shouldRejectDuplicateEmailOnRegister() {
        var repository = new InMemoryUserRepository();
        AuthUseCase useCase = new AuthService(repository, FAKE_HASHER, DIRECT_RUNNER);
        useCase.register("user@example.com", "secret-1");

        assertThatThrownBy(() -> useCase.register("USER@example.com", "secret-2"))
                .isInstanceOf(DuplicateEmailException.class)
                .hasMessageContaining("user@example.com");
    }

    @Test
    void shouldReturnCurrentUserWithNormalizedEmail() {
        var repository = new InMemoryUserRepository();
        AuthUseCase useCase = new AuthService(repository, FAKE_HASHER, DIRECT_RUNNER);
        useCase.register("user@example.com", "secret");

        AuthenticatedUser current = useCase.currentUser("  USER@Example.com ");

        assertThat(current.id()).isEqualTo(1L);
        assertThat(current.email()).isEqualTo("user@example.com");
        assertThat(current.role()).isEqualTo("USER");
    }

    @Test
    void shouldRejectBlankEmail() {
        var repository = new InMemoryUserRepository();
        AuthUseCase useCase = new AuthService(repository, FAKE_HASHER, DIRECT_RUNNER);

        assertThatThrownBy(() -> useCase.register("   ", "secret"))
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
        public User save(User user) {
            User saved = user.id() == null
                    ? new User(nextId++, user.email(), user.password(), user.role(), user.weeklyBudgetAmount())
                    : user;
            byEmail.put(saved.email(), saved);
            return saved;
        }
    }
}
