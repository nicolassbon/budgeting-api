package dio.budgeting.application.input;

import dio.budgeting.domain.Category;

import java.time.Instant;

public record PersistTransactionInput(
        String description,
        long amount,
        Category category,
        Instant occurredAt
) {
    public static PersistTransactionInput of(String description, long amount, Category category) {
        return new PersistTransactionInput(description, amount, category, null);
    }

    public static PersistTransactionInput of(String description, long amount, Category category, Instant occurredAt) {
        return new PersistTransactionInput(description, amount, category, occurredAt);
    }
}

