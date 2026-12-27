package dio.budgeting.application.auth;

import dio.budgeting.application.port.out.PasswordHasher;
import dio.budgeting.application.port.out.PasswordResetMailSender;
import dio.budgeting.application.port.out.TransactionRunner;
import dio.budgeting.domain.user.PasswordResetToken;
import dio.budgeting.domain.user.PasswordResetTokenRepository;
import dio.budgeting.domain.user.User;
import dio.budgeting.domain.user.UserRepository;
import dio.budgeting.domain.user.UserRole;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PasswordResetServiceTest {

    private static final Instant NOW = Instant.parse("2026-07-01T12:00:00Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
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
    void shouldCreateTokenInvalidatePreviousAndSendResetLink() {
        var userRepository = new InMemoryUserRepository(
                new User(10L, "user@example.com", "old-hash", UserRole.USER, new BigDecimal("500.00"))
        );
        var tokenRepository = new InMemoryTokenRepository();
        var mailSender = new CapturingMailSender();
        var settings = new PasswordResetSettings("https://app.example.com/reset", Duration.ofMinutes(30));
        var service = new PasswordResetService(
                userRepository,
                tokenRepository,
                mailSender,
                FAKE_HASHER,
                settings,
                FIXED_CLOCK,
                DIRECT_RUNNER
        );

        service.requestReset("  USER@Example.com ");

        assertThat(tokenRepository.invalidatedUserId).isEqualTo(10L);
        assertThat(tokenRepository.invalidatedAt).isEqualTo(NOW);
        assertThat(tokenRepository.savedTokens).hasSize(1);
        PasswordResetToken saved = tokenRepository.savedTokens.getFirst();
        assertThat(saved.userId()).isEqualTo(10L);
        assertThat(saved.expiresAt()).isEqualTo(NOW.plus(Duration.ofMinutes(30)));
        assertThat(saved.usedAt()).isNull();
        assertThat(saved.createdAt()).isEqualTo(NOW);

        assertThat(mailSender.sentEmails).hasSize(1);
        PasswordResetEmail sent = mailSender.sentEmails.getFirst();
        assertThat(sent.to()).isEqualTo("user@example.com");
        assertThat(sent.resetLink()).startsWith("https://app.example.com/reset?token=");
        assertThat(URI.create(sent.resetLink()).getQuery()).startsWith("token=");
    }

    @Test
    void shouldAppendTokenQueryParamWhenBaseUrlAlreadyHasQuery() {
        var userRepository = new InMemoryUserRepository(
                new User(10L, "user@example.com", "old-hash", UserRole.USER, null)
        );
        var tokenRepository = new InMemoryTokenRepository();
        var mailSender = new CapturingMailSender();
        var settings = new PasswordResetSettings("https://app.example.com/reset?lang=es", Duration.ofMinutes(15));
        var service = new PasswordResetService(
                userRepository,
                tokenRepository,
                mailSender,
                FAKE_HASHER,
                settings,
                FIXED_CLOCK,
                DIRECT_RUNNER
        );

        service.requestReset("user@example.com");

        assertThat(mailSender.sentEmails).hasSize(1);
        assertThat(mailSender.sentEmails.getFirst().resetLink())
                .startsWith("https://app.example.com/reset?lang=es&token=");
    }

    @Test
    void shouldPlaceTokenBeforeFragmentWhenBaseUrlHasOne() {
        var userRepository = new InMemoryUserRepository(
                new User(10L, "user@example.com", "old-hash", UserRole.USER, null)
        );
        var mailSender = new CapturingMailSender();
        var service = new PasswordResetService(
                userRepository,
                new InMemoryTokenRepository(),
                mailSender,
                FAKE_HASHER,
                new PasswordResetSettings("https://app.example.com/reset#form", Duration.ofMinutes(15)),
                FIXED_CLOCK,
                DIRECT_RUNNER
        );

        service.requestReset("user@example.com");

        assertThat(mailSender.sentEmails).hasSize(1);
        URI link = URI.create(mailSender.sentEmails.getFirst().resetLink());
        assertThat(link.getPath()).isEqualTo("/reset");
        assertThat(link.getQuery()).matches("token=[A-Za-z0-9_-]+");
        assertThat(link.getFragment()).isEqualTo("form");
    }

    @Test
    void shouldDoNothingWhenRequestingResetForUnknownOrBlankEmail() {
        var userRepository = new InMemoryUserRepository();
        var tokenRepository = new InMemoryTokenRepository();
        var mailSender = new CapturingMailSender();
        var service = new PasswordResetService(
                userRepository,
                tokenRepository,
                mailSender,
                FAKE_HASHER,
                new PasswordResetSettings(null, null),
                FIXED_CLOCK,
                DIRECT_RUNNER
        );

        service.requestReset("missing@example.com");
        service.requestReset("   ");

        assertThat(tokenRepository.savedTokens).isEmpty();
        assertThat(mailSender.sentEmails).isEmpty();
    }

    @Test
    void shouldResetPasswordAndMarkTokenUsedWhenTokenIsValid() {
        UUID sub = UUID.randomUUID();
        var userRepository = new InMemoryUserRepository(
                new User(10L, "user@example.com", "old-hash", UserRole.USER, new BigDecimal("750.00"), sub)
        );
        var tokenRepository = new InMemoryTokenRepository();
        var mailSender = new CapturingMailSender();
        var service = new PasswordResetService(
                userRepository,
                tokenRepository,
                mailSender,
                FAKE_HASHER,
                new PasswordResetSettings("https://app.example.com/reset", Duration.ofMinutes(30)),
                FIXED_CLOCK,
                DIRECT_RUNNER
        );

        service.requestReset("user@example.com");
        String rawToken = extractToken(mailSender.sentEmails.getFirst().resetLink());

        service.resetPassword(rawToken, "new-secret");

        User updatedUser = userRepository.findById(10L).orElseThrow();
        assertThat(updatedUser.password()).isEqualTo("hashed:new-secret");
        assertThat(updatedUser.weeklyBudgetAmount()).isEqualByComparingTo("750.00");
        assertThat(updatedUser.sub()).isEqualTo(sub);
        assertThat(tokenRepository.savedTokens.getLast().usedAt()).isEqualTo(NOW);
    }

    @Test
    void shouldRejectBlankUnknownExpiredOrUsedTokens() {
        var userRepository = new InMemoryUserRepository(
                new User(10L, "user@example.com", "old-hash", UserRole.USER, null)
        );
        var tokenRepository = new InMemoryTokenRepository();
        var mailSender = new CapturingMailSender();
        var service = new PasswordResetService(
                userRepository,
                tokenRepository,
                mailSender,
                FAKE_HASHER,
                new PasswordResetSettings("https://app.example.com/reset", Duration.ofMinutes(30)),
                FIXED_CLOCK,
                DIRECT_RUNNER
        );

        assertThatThrownBy(() -> service.resetPassword("   ", "new-secret"))
                .isInstanceOf(PasswordResetTokenInvalidException.class);
        assertThatThrownBy(() -> service.resetPassword("unknown-token", "new-secret"))
                .isInstanceOf(PasswordResetTokenInvalidException.class);

        service.requestReset("user@example.com");
        String rawToken = extractToken(mailSender.sentEmails.getFirst().resetLink());

        var expiredService = new PasswordResetService(
                userRepository,
                tokenRepository,
                mailSender,
                FAKE_HASHER,
                new PasswordResetSettings("https://app.example.com/reset", Duration.ofMinutes(30)),
                Clock.fixed(NOW.plus(Duration.ofMinutes(31)), ZoneOffset.UTC),
                DIRECT_RUNNER
        );
        assertThatThrownBy(() -> expiredService.resetPassword(rawToken, "new-secret"))
                .isInstanceOf(PasswordResetTokenInvalidException.class);

        service.resetPassword(rawToken, "new-secret");
        assertThatThrownBy(() -> service.resetPassword(rawToken, "another-secret"))
                .isInstanceOf(PasswordResetTokenInvalidException.class);
    }

    private static String extractToken(String resetLink) {
        String query = URI.create(resetLink).getQuery();
        for (String param : query.split("&")) {
            if (param.startsWith("token=")) {
                return param.substring("token=".length());
            }
        }
        throw new IllegalArgumentException("Missing token in " + resetLink);
    }

    private static final class CapturingMailSender implements PasswordResetMailSender {
        private final List<PasswordResetEmail> sentEmails = new ArrayList<>();

        @Override
        public void send(PasswordResetEmail email) {
            sentEmails.add(email);
        }
    }

    private static final class InMemoryUserRepository implements UserRepository {
        private User storedUser;

        private InMemoryUserRepository() {
        }

        private InMemoryUserRepository(User initialUser) {
            this.storedUser = initialUser;
        }

        @Override
        public Optional<User> findById(Long id) {
            return Optional.ofNullable(storedUser).filter(user -> user.id().equals(id));
        }

        @Override
        public Optional<User> findByEmail(String email) {
            return Optional.ofNullable(storedUser).filter(user -> user.email().equals(email));
        }

        @Override
        public Optional<User> findBySub(UUID sub) {
            return Optional.ofNullable(storedUser).filter(user -> sub.equals(user.sub()));
        }

        @Override
        public User save(User user) {
            this.storedUser = user;
            return user;
        }
    }

    private static final class InMemoryTokenRepository implements PasswordResetTokenRepository {
        private final List<PasswordResetToken> savedTokens = new ArrayList<>();
        private Long invalidatedUserId;
        private Instant invalidatedAt;

        @Override
        public PasswordResetToken save(PasswordResetToken token) {
            PasswordResetToken stored = token.id() == null
                    ? new PasswordResetToken(savedTokens.size() + 1L, token.userId(), token.tokenHash(), token.expiresAt(), token.usedAt(), token.createdAt())
                    : token;
            savedTokens.add(stored);
            return stored;
        }

        @Override
        public Optional<PasswordResetToken> findByTokenHash(String tokenHash) {
            for (int i = savedTokens.size() - 1; i >= 0; i--) {
                if (savedTokens.get(i).tokenHash().equals(tokenHash)) {
                    return Optional.of(savedTokens.get(i));
                }
            }
            return Optional.empty();
        }

        @Override
        public void markUnusedTokensUsedForUser(Long userId, Instant usedAt) {
            this.invalidatedUserId = userId;
            this.invalidatedAt = usedAt;
        }
    }
}
