package dio.budgeting.application.port.in;

import dio.budgeting.application.auth.AuthenticatedUser;

import java.math.BigDecimal;

public interface AuthUseCase {
    AuthenticatedUser register(String email, String password);

    AuthenticatedUser currentUser(String email);

    BigDecimal currentWeeklyBudget(String email);

    BigDecimal updateWeeklyBudget(String email, BigDecimal amount);
}
