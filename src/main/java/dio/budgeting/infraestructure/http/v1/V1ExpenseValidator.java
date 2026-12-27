package dio.budgeting.infraestructure.http.v1;

import dio.budgeting.application.v1.V1ExpenseService;
import dio.budgeting.domain.Currency;
import dio.budgeting.domain.expense.V1Expense;
import tools.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

public final class V1ExpenseValidator {

    private static final Pattern STRICT_UUID = Pattern.compile(
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$"
    );
    private static final Pattern STRICT_DAY = Pattern.compile("^\\d{4}-\\d{2}-\\d{2}$");
    private static final Pattern CATEGORY_ID = Pattern.compile("^[a-z0-9-]{1,64}$");
    private static final int MAX_DESCRIPTION_CODE_POINTS = 200;

    private V1ExpenseValidator() {
    }

    public static LocalDate parseRequiredDay(String raw, String field) {
        if (raw == null) {
            throw new V1ValidationException("Missing required field: " + field);
        }
        return parseDay(raw, field);
    }

    public static Optional<String> parseOptionalCategoryId(String raw) {
        if (raw == null) {
            return Optional.empty();
        }
        return Optional.of(validateCategoryId(raw, "categoryId"));
    }

    public static V1Expense parsePutExpense(String rawPathId, JsonNode body) {
        UUID pathId = parseStrictUuid(rawPathId, "id");

        if (body == null || !body.isObject()) {
            throw new V1ValidationException("Invalid request body: expected JSON object");
        }

        UUID bodyId = parseStrictUuid(requireString(body, "id"), "id");
        if (!pathId.equals(bodyId)) {
            throw new V1ValidationException("Invalid field: id must match path");
        }

        String description = validateDescription(requireString(body, "description"));
        long amountCents = requireIntegralLong(body, "amountCents");
        if (amountCents < V1ExpenseService.MIN_AMOUNT_CENTS || amountCents > V1ExpenseService.MAX_AMOUNT_CENTS) {
            throw new V1ValidationException("Invalid field: amountCents");
        }

        Currency currency = parseCurrency(requireString(body, "currency"));
        String categoryId = validateCategoryId(requireString(body, "categoryId"), "categoryId");
        LocalDate day = parseDay(requireString(body, "day"), "day");
        boolean deleted = requireBoolean(body, "deleted");
        long updatedAt = requireIntegralLong(body, "updatedAt");
        if (updatedAt < 0) {
            throw new V1ValidationException("Invalid field: updatedAt");
        }

        return new V1Expense(bodyId, description, amountCents, currency, categoryId, day, deleted, updatedAt);
    }

    private static String requireString(JsonNode body, String field) {
        JsonNode node = body.get(field);
        if (node == null || node.isNull()) {
            throw new V1ValidationException("Missing required field: " + field);
        }
        if (!node.isString()) {
            throw new V1ValidationException("Invalid field: " + field);
        }
        String value = node.asString();
        if (containsNul(value)) {
            throw new V1ValidationException("Invalid field: " + field);
        }
        return value;
    }

    private static long requireIntegralLong(JsonNode body, String field) {
        JsonNode node = body.get(field);
        if (node == null || node.isNull()) {
            throw new V1ValidationException("Missing required field: " + field);
        }
        if (!node.isIntegralNumber() || !node.canConvertToLong()) {
            throw new V1ValidationException("Invalid field: " + field);
        }
        return node.longValue();
    }

    private static boolean requireBoolean(JsonNode body, String field) {
        JsonNode node = body.get(field);
        if (node == null || node.isNull()) {
            throw new V1ValidationException("Missing required field: " + field);
        }
        if (!node.isBoolean()) {
            throw new V1ValidationException("Invalid field: " + field);
        }
        return node.booleanValue();
    }

    private static UUID parseStrictUuid(String raw, String field) {
        if (raw == null || containsNul(raw) || !STRICT_UUID.matcher(raw).matches()) {
            throw new V1ValidationException("Invalid field: " + field);
        }
        return UUID.fromString(raw);
    }

    private static String validateDescription(String value) {
        int codePoints = value.codePointCount(0, value.length());
        if (codePoints < 1 || codePoints > MAX_DESCRIPTION_CODE_POINTS) {
            throw new V1ValidationException("Invalid field: description");
        }
        return value;
    }

    private static Currency parseCurrency(String raw) {
        return switch (raw) {
            case "ARS" -> Currency.ARS;
            case "USD" -> Currency.USD;
            default -> throw new V1ValidationException("Invalid field: currency");
        };
    }

    private static String validateCategoryId(String raw, String field) {
        if (containsNul(raw) || !CATEGORY_ID.matcher(raw).matches()) {
            throw new V1ValidationException("Invalid field: " + field);
        }
        return raw;
    }

    private static LocalDate parseDay(String raw, String field) {
        if (containsNul(raw) || !STRICT_DAY.matcher(raw).matches()) {
            throw new V1ValidationException("Invalid field: " + field);
        }
        try {
            LocalDate parsed = LocalDate.parse(raw);
            if (parsed.getYear() < 1 || !parsed.toString().equals(raw)) {
                throw new V1ValidationException("Invalid field: " + field);
            }
            return parsed;
        } catch (DateTimeParseException ex) {
            throw new V1ValidationException("Invalid field: " + field);
        }
    }

    private static boolean containsNul(String value) {
        return value.indexOf('\u0000') >= 0;
    }
}
