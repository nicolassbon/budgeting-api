package dio.budgeting.application.port.in;

import dio.budgeting.domain.expense.V1Expense;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface V1ExpenseUseCase {
    List<V1Expense> list(Long ownerId, LocalDate from, LocalDate to, Optional<String> categoryId);

    V1Expense put(Long ownerId, V1Expense incoming);
}
