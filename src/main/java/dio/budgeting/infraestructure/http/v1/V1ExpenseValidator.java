package dio.budgeting.infraestructure.http.v1;

import dio.budgeting.domain.expense.V1Expense;
import tools.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

public final class V1ExpenseValidator {

    private V1ExpenseValidator() {
    }

    public static LocalDate parseRequiredDay(String raw, String field) {
        if (raw == null) {
            throw new V1ValidationException("Missing required field: " + field);
        }
        return V1RecordValidator.parseDay(raw, field);
    }

    public static Optional<String> parseOptionalCategoryId(String raw) {
        if (raw == null) {
            return Optional.empty();
        }
        return Optional.of(V1RecordValidator.validateCategoryId(raw, "categoryId"));
    }

    public static V1Expense parsePutExpense(String rawPathId, JsonNode body) {
        UUID pathId = V1RecordValidator.parseStrictUuid(rawPathId, "id");

        if (body == null || !body.isObject()) {
            throw new V1ValidationException("Invalid request body: expected JSON object");
        }

        UUID bodyId = V1RecordValidator.parseStrictUuid(V1RecordValidator.requireString(body, "id", "id"), "id");
        if (!pathId.equals(bodyId)) {
            throw new V1ValidationException("Invalid field: id must match path");
        }

        return V1RecordValidator.parseExpenseAfterId(bodyId, body);
    }
}
