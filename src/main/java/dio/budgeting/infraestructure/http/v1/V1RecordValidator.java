package dio.budgeting.infraestructure.http.v1;

import dio.budgeting.application.v1.V1ExpenseService;
import dio.budgeting.domain.Currency;
import dio.budgeting.domain.category.V1Category;
import dio.budgeting.domain.expense.V1Expense;
import dio.budgeting.domain.subscription.PlanInterval;
import dio.budgeting.domain.subscription.SubscriptionPlan;
import dio.budgeting.domain.subscription.V1Subscription;
import tools.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

public final class V1RecordValidator {

    private static final Pattern STRICT_UUID = Pattern.compile(
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$"
    );
    private static final Pattern STRICT_DAY = Pattern.compile("^\\d{4}-\\d{2}-\\d{2}$");
    private static final Pattern CATEGORY_ID = Pattern.compile("^[a-z0-9-]{1,64}$");

    private static final int MAX_CATEGORY_NAME_CODE_POINTS = 40;
    private static final int MAX_DESCRIPTION_CODE_POINTS = 200;
    private static final int MAX_SUBSCRIPTION_NAME_CODE_POINTS = 40;
    private static final int MAX_SERVICE_CODE_POINTS = 20;
    private static final int MAX_ACCOUNT_CODE_POINTS = 40;
    private static final int MAX_NOTE_CODE_POINTS = 200;
    private static final int MIN_PLANS = 1;
    private static final int MAX_PLANS = 200;
    private static final int MIN_FREE_EVERY = 2;
    private static final int MAX_FREE_EVERY = 12;
    private static final int MIN_INSTALMENTS = 1;
    private static final int MAX_INSTALMENTS = 120;

    private V1RecordValidator() {
    }

    public static V1Category parseCategory(JsonNode body) {
        requireRecordObject(body);
        String id = validateCategoryId(requireString(body, "id", "id"), "id");
        String name = requireBoundedString(body, "name", "name", 1, MAX_CATEGORY_NAME_CODE_POINTS, true);
        boolean deleted = requireBoolean(body, "deleted", "deleted");
        long updatedAt = requireMillis(body, "updatedAt", "updatedAt");
        return new V1Category(id, name, deleted, updatedAt);
    }

    public static V1Expense parseExpense(JsonNode body) {
        requireRecordObject(body);
        UUID id = parseStrictUuid(requireString(body, "id", "id"), "id");
        return parseExpenseAfterId(id, body, true);
    }

    static V1Expense parseExpenseAfterId(UUID id, JsonNode body) {
        return parseExpenseAfterId(id, body, false);
    }

    private static V1Expense parseExpenseAfterId(UUID id, JsonNode body, boolean rejectUnpairedSurrogates) {
        String description = requireBoundedString(body, "description", "description", 1, MAX_DESCRIPTION_CODE_POINTS, rejectUnpairedSurrogates);
        long amountCents = requireCents(body, "amountCents", "amountCents");
        Currency currency = parseCurrency(requireString(body, "currency", "currency"), "currency");
        String categoryId = validateCategoryId(requireString(body, "categoryId", "categoryId"), "categoryId");
        LocalDate day = parseDay(requireString(body, "day", "day"), "day");
        boolean deleted = requireBoolean(body, "deleted", "deleted");
        long updatedAt = requireMillis(body, "updatedAt", "updatedAt");
        return new V1Expense(id, description, amountCents, currency, categoryId, day, deleted, updatedAt);
    }

    public static V1Subscription parseSubscription(JsonNode body) {
        requireRecordObject(body);
        UUID id = parseStrictUuid(requireString(body, "id", "id"), "id");
        String name = requireBoundedString(body, "name", "name", 1, MAX_SUBSCRIPTION_NAME_CODE_POINTS, true);
        String service = requireBoundedString(body, "service", "service", 0, MAX_SERVICE_CODE_POINTS, true);
        String account = requireBoundedString(body, "account", "account", 0, MAX_ACCOUNT_CODE_POINTS, true);
        String note = requireBoundedString(body, "note", "note", 0, MAX_NOTE_CODE_POINTS, true);
        List<SubscriptionPlan> plans = parsePlans(body);
        LocalDate created = parseDay(requireString(body, "created", "created"), "created");
        boolean ended = requireBoolean(body, "ended", "ended");
        boolean deleted = requireBoolean(body, "deleted", "deleted");
        long updatedAt = requireMillis(body, "updatedAt", "updatedAt");
        return new V1Subscription(id, name, service, account, note, plans, created, ended, deleted, updatedAt);
    }

    private static List<SubscriptionPlan> parsePlans(JsonNode body) {
        JsonNode plansNode = body.get("plans");
        if (plansNode == null || plansNode.isNull()) {
            throw new V1ValidationException("Missing required field: plans");
        }
        if (!plansNode.isArray()) {
            throw new V1ValidationException("Invalid field: plans");
        }
        int size = plansNode.size();
        if (size < MIN_PLANS || size > MAX_PLANS) {
            throw new V1ValidationException("Invalid field: plans");
        }

        List<SubscriptionPlan> plans = new ArrayList<>(size);
        LocalDate previousFrom = null;
        for (int i = 0; i < size; i++) {
            String prefix = "plans[" + i + "]";
            JsonNode planNode = plansNode.get(i);
            if (planNode == null || !planNode.isObject()) {
                throw new V1ValidationException("Invalid field: " + prefix);
            }

            String fromPath = prefix + ".from";
            LocalDate from = parseDay(requireString(planNode, "from", fromPath), fromPath);
            if (previousFrom != null && !from.isAfter(previousFrom)) {
                throw new V1ValidationException("Invalid field: " + fromPath);
            }
            previousFrom = from;

            boolean paused = requireBoolean(planNode, "paused", prefix + ".paused");
            long amountCents = requireCents(planNode, "amountCents", prefix + ".amountCents");
            Currency currency = parseCurrency(requireString(planNode, "currency", prefix + ".currency"), prefix + ".currency");
            PlanInterval every = parsePlanInterval(requireString(planNode, "every", prefix + ".every"), prefix + ".every");
            LocalDate start = parseDay(requireString(planNode, "start", prefix + ".start"), prefix + ".start");
            Integer freeEvery = requireNullableInt(planNode, "freeEvery", prefix + ".freeEvery", MIN_FREE_EVERY, MAX_FREE_EVERY);
            Integer instalments = requireNullableInt(planNode, "instalments", prefix + ".instalments", MIN_INSTALMENTS, MAX_INSTALMENTS);

            plans.add(new SubscriptionPlan(from, paused, amountCents, currency, every, start, freeEvery, instalments));
        }
        return plans;
    }

    private static void requireRecordObject(JsonNode body) {
        if (body == null || !body.isObject()) {
            throw new V1ValidationException("Invalid field: record");
        }
    }

    static String requireString(JsonNode body, String field, String path) {
        JsonNode node = body.get(field);
        if (node == null || node.isNull()) {
            throw new V1ValidationException("Missing required field: " + path);
        }
        if (!node.isString()) {
            throw new V1ValidationException("Invalid field: " + path);
        }
        String value = node.asString();
        if (containsNul(value)) {
            throw new V1ValidationException("Invalid field: " + path);
        }
        return value;
    }

    private static String requireBoundedString(JsonNode body,
                                               String field,
                                               String path,
                                               int minCodePoints,
                                               int maxCodePoints,
                                               boolean rejectUnpairedSurrogates) {
        String value = requireString(body, field, path);
        if (rejectUnpairedSurrogates && containsUnpairedSurrogate(value)) {
            throw new V1ValidationException("Invalid field: " + path);
        }
        int codePoints = value.codePointCount(0, value.length());
        if (codePoints < minCodePoints || codePoints > maxCodePoints) {
            throw new V1ValidationException("Invalid field: " + path);
        }
        return value;
    }

    private static long requireIntegralLong(JsonNode body, String field, String path) {
        JsonNode node = body.get(field);
        if (node == null || node.isNull()) {
            throw new V1ValidationException("Missing required field: " + path);
        }
        if (!node.isIntegralNumber() || !node.canConvertToLong()) {
            throw new V1ValidationException("Invalid field: " + path);
        }
        return node.longValue();
    }

    static long requireMillis(JsonNode body, String field, String path) {
        long value = requireIntegralLong(body, field, path);
        if (value < 0) {
            throw new V1ValidationException("Invalid field: " + path);
        }
        return value;
    }

    private static long requireCents(JsonNode body, String field, String path) {
        long value = requireIntegralLong(body, field, path);
        if (value < V1ExpenseService.MIN_AMOUNT_CENTS || value > V1ExpenseService.MAX_AMOUNT_CENTS) {
            throw new V1ValidationException("Invalid field: " + path);
        }
        return value;
    }

    private static Integer requireNullableInt(JsonNode body, String field, String path, int min, int max) {
        if (!body.has(field)) {
            throw new V1ValidationException("Missing required field: " + path);
        }
        JsonNode node = body.get(field);
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isIntegralNumber() || !node.canConvertToInt()) {
            throw new V1ValidationException("Invalid field: " + path);
        }
        int value = node.intValue();
        if (value < min || value > max) {
            throw new V1ValidationException("Invalid field: " + path);
        }
        return value;
    }

    private static boolean requireBoolean(JsonNode body, String field, String path) {
        JsonNode node = body.get(field);
        if (node == null || node.isNull()) {
            throw new V1ValidationException("Missing required field: " + path);
        }
        if (!node.isBoolean()) {
            throw new V1ValidationException("Invalid field: " + path);
        }
        return node.booleanValue();
    }

    static UUID parseStrictUuid(String raw, String path) {
        if (raw == null || containsNul(raw) || !STRICT_UUID.matcher(raw).matches()) {
            throw new V1ValidationException("Invalid field: " + path);
        }
        return UUID.fromString(raw);
    }

    private static Currency parseCurrency(String raw, String path) {
        return switch (raw) {
            case "ARS" -> Currency.ARS;
            case "USD" -> Currency.USD;
            default -> throw new V1ValidationException("Invalid field: " + path);
        };
    }

    private static PlanInterval parsePlanInterval(String raw, String path) {
        return switch (raw) {
            case "month" -> PlanInterval.MONTH;
            case "year" -> PlanInterval.YEAR;
            default -> throw new V1ValidationException("Invalid field: " + path);
        };
    }

    static String validateCategoryId(String raw, String path) {
        if (containsNul(raw) || !CATEGORY_ID.matcher(raw).matches()) {
            throw new V1ValidationException("Invalid field: " + path);
        }
        return raw;
    }

    static LocalDate parseDay(String raw, String path) {
        if (containsNul(raw) || !STRICT_DAY.matcher(raw).matches()) {
            throw new V1ValidationException("Invalid field: " + path);
        }
        try {
            LocalDate parsed = LocalDate.parse(raw);
            if (parsed.getYear() < 1 || !parsed.toString().equals(raw)) {
                throw new V1ValidationException("Invalid field: " + path);
            }
            return parsed;
        } catch (DateTimeParseException ex) {
            throw new V1ValidationException("Invalid field: " + path);
        }
    }

    private static boolean containsNul(String value) {
        return value.indexOf('\u0000') >= 0;
    }

    private static boolean containsUnpairedSurrogate(String value) {
        int len = value.length();
        for (int i = 0; i < len; i++) {
            char c = value.charAt(i);
            if (Character.isHighSurrogate(c)) {
                if (i + 1 >= len || !Character.isLowSurrogate(value.charAt(i + 1))) {
                    return true;
                }
                i++;
            } else if (Character.isLowSurrogate(c)) {
                return true;
            }
        }
        return false;
    }
}
