package dio.budgeting.application.auth;

import dio.budgeting.application.port.in.AuthUseCase;
import dio.budgeting.application.port.out.PasswordHasher;
import dio.budgeting.application.port.out.TransactionRunner;
import dio.budgeting.domain.user.User;
import dio.budgeting.domain.user.UserRepository;
import dio.budgeting.domain.user.UserRole;

import java.math.BigDecimal;

public class AuthService implements AuthUseCase {
    private final UserRepository userRepository;
    private final PasswordHasher passwordHasher;
    private final TransactionRunner transactionRunner;

    public AuthService(UserRepository userRepository,
                       PasswordHasher passwordHasher,
                       TransactionRunner transactionRunner) {
        this.userRepository = userRepository;
        this.passwordHasher = passwordHasher;
        this.transactionRunner = transactionRunner;
    }

    @Override
    public AuthenticatedUser register(String email, String password) {
        return transactionRunner.execute(() -> {
            String normalizedEmail = normalize(email);
            userRepository.findByEmail(normalizedEmail).ifPresent(user -> {
                throw new DuplicateEmailException(normalizedEmail);
            });

            User saved = userRepository.save(new User(null, normalizedEmail, passwordHasher.encode(password), UserRole.USER, null));
            return AuthenticatedUser.from(saved);
        });
    }

    @Override
    public AuthenticatedUser currentUser(String email) {
        return transactionRunner.executeReadOnly(() -> AuthenticatedUser.from(requireUser(email)));
    }

    @Override
    public BigDecimal currentWeeklyBudget(String email) {
        return transactionRunner.executeReadOnly(() -> requireUser(email).weeklyBudgetAmount());
    }

    @Override
    public BigDecimal updateWeeklyBudget(String email, BigDecimal amount) {
        return transactionRunner.execute(() -> {
            User existing = requireUser(email);
            User updated = new User(existing.id(), existing.email(), existing.password(), existing.role(), amount);

            return userRepository.save(updated).weeklyBudgetAmount();
        });
    }

    private User requireUser(String email) {
        return userRepository.findByEmail(normalize(email))
                .orElseThrow(() -> new IllegalStateException("Authenticated user not found"));
    }

    private static String normalize(String email) {
        if (email == null || email.isBlank()) {
            throw new IllegalArgumentException("Email must not be blank");
        }
        return email.trim().toLowerCase();
    }
}
