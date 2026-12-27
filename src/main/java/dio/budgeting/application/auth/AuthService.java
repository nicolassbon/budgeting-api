package dio.budgeting.application.auth;

import dio.budgeting.application.port.in.AuthUseCase;
import dio.budgeting.application.port.out.TransactionRunner;
import dio.budgeting.domain.user.User;
import dio.budgeting.domain.user.UserRepository;

import java.math.BigDecimal;

public class AuthService implements AuthUseCase {
    private final UserRepository userRepository;
    private final TransactionRunner transactionRunner;

    public AuthService(UserRepository userRepository,
                       TransactionRunner transactionRunner) {
        this.userRepository = userRepository;
        this.transactionRunner = transactionRunner;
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
            User updated = new User(existing.id(), existing.email(), existing.password(), existing.role(), amount, existing.sub());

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
