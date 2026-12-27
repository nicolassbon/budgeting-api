package dio.budgeting.domain.expense;

import dio.budgeting.domain.Currency;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public record ExpenseChangeLogEntry(
        Long id,
        Long ownerId,
        UUID expenseId,
        String outcome,
        String description,
        long amountCents,
        Currency currency,
        String categoryId,
        LocalDate day,
        boolean deleted,
        long updatedAt,
        Instant loggedAt
) {
}
