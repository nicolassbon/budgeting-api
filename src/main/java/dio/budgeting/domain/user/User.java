package dio.budgeting.domain.user;

import java.math.BigDecimal;
import java.util.UUID;

public record User(Long id, String email, String password, UserRole role, BigDecimal weeklyBudgetAmount, UUID sub) {

    public User(Long id, String email, String password, UserRole role, BigDecimal weeklyBudgetAmount) {
        this(id, email, password, role, weeklyBudgetAmount, null);
    }
}
