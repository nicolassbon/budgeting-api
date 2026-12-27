package dio.budgeting.infraestructure.persistence;

import dio.budgeting.BudgetingApplication;
import dio.budgeting.application.auth.PasswordResetService;
import dio.budgeting.application.auth.PasswordResetSettings;
import dio.budgeting.application.port.out.TransactionRunner;
import dio.budgeting.domain.user.PasswordResetToken;
import dio.budgeting.domain.user.PasswordResetTokenRepository;
import dio.budgeting.domain.user.User;
import dio.budgeting.domain.user.UserRepository;
import dio.budgeting.domain.user.UserRole;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(classes = BudgetingApplication.class, properties = {
        "spring.ai.openai.api-key=test-key",
        "spring.docker.compose.enabled=false"
})
@Testcontainers
class SpringTransactionRunnerIT {
    @Container
    private static final PostgreSQLContainer<?> POSTGRESQL = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("budgeting")
            .withUsername("app")
            .withPassword("app");

    @DynamicPropertySource
    static void configureDatabase(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRESQL::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRESQL::getUsername);
        registry.add("spring.datasource.password", POSTGRESQL::getPassword);
    }

    @Autowired
    private TransactionRunner transactionRunner;

    @Autowired
    private UserRepository userRepository;

    @Test
    void shouldCommitWritesWhenActionSucceeds() {
        String email = uniqueEmail();

        transactionRunner.execute(() -> userRepository.save(newUser(email, "hash")));

        assertThat(userRepository.findByEmail(email)).isPresent();
    }

    @Test
    void shouldRollBackEarlierWritesWhenActionFails() {
        String email = uniqueEmail();

        assertThatThrownBy(() -> transactionRunner.executeVoid(() -> {
            userRepository.save(newUser(email, "hash"));
            throw new IllegalStateException("failure after write");
        })).isInstanceOf(IllegalStateException.class).hasMessage("failure after write");

        assertThat(userRepository.findByEmail(email)).isEmpty();
    }

    @Test
    void shouldKeepOldPasswordWhenMarkingResetTokenUsedFails() {
        User user = userRepository.save(newUser(uniqueEmail(), "old-hash"));
        var service = new PasswordResetService(
                userRepository,
                new FailingOnSaveTokenRepository(user.id()),
                email -> { },
                raw -> "hashed:" + raw,
                new PasswordResetSettings("https://app.example.com/reset", Duration.ofMinutes(30)),
                Clock.systemUTC(),
                transactionRunner
        );

        assertThatThrownBy(() -> service.resetPassword("raw-token", "new-secret"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("token save failed");

        assertThat(userRepository.findById(user.id()).orElseThrow().password()).isEqualTo("old-hash");
    }

    private static String uniqueEmail() {
        return UUID.randomUUID() + "@example.com";
    }

    private static User newUser(String email, String password) {
        return new User(null, email, password, UserRole.USER, null);
    }

    private record FailingOnSaveTokenRepository(Long userId) implements PasswordResetTokenRepository {
        @Override
        public PasswordResetToken save(PasswordResetToken token) {
            throw new IllegalStateException("token save failed");
        }

        @Override
        public Optional<PasswordResetToken> findByTokenHash(String tokenHash) {
            Instant now = Instant.now();
            return Optional.of(new PasswordResetToken(1L, userId, tokenHash, now.plusSeconds(600), null, now));
        }

        @Override
        public void markUnusedTokensUsedForUser(Long userId, Instant usedAt) {
        }
    }
}
