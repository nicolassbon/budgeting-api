package dio.budgeting.domain.expense;

import dio.budgeting.domain.Currency;

import java.time.LocalDate;
import java.util.UUID;

public record V1Expense(
        UUID id,
        String description,
        long amountCents,
        Currency currency,
        String categoryId,
        LocalDate day,
        boolean deleted,
        long updatedAt
) {
    public V1Expense withUpdatedAt(long updatedAt) {
        return new V1Expense(id, description, amountCents, currency, categoryId, day, deleted, updatedAt);
    }
}
