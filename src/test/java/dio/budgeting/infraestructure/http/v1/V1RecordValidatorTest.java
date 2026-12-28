package dio.budgeting.infraestructure.http.v1;

import dio.budgeting.application.v1.V1ExpenseService;
import dio.budgeting.domain.Currency;
import dio.budgeting.domain.category.V1Category;
import dio.budgeting.domain.expense.V1Expense;
import dio.budgeting.domain.subscription.PlanInterval;
import dio.budgeting.domain.subscription.SubscriptionPlan;
import dio.budgeting.domain.subscription.V1Subscription;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class V1RecordValidatorTest {

    private static final JsonMapper JSON_MAPPER = JsonMapper.builder().build();
    private static final String SENTINEL = "SENSITIVE_TOKEN_98765";

    // --- Category ---

    @Test
    void shouldParseValidCategoryAtSchemaEdgesAndIgnoreUnknownFields() {
        String maxId = "a".repeat(64);
        String maxNameWithEmoji = "\uD83C\uDF55".repeat(40); // 40 code points, 80 UTF-16 chars
        ObjectNode node = validCategoryNode();
        node.put("id", maxId);
        node.put("name", maxNameWithEmoji);
        node.put("deleted", true);
        node.put("updatedAt", 0L);
        node.put("unknownExtra", "ignored");

        V1Category parsed = V1RecordValidator.parseCategory(node);

        assertThat(parsed).isEqualTo(new V1Category(maxId, maxNameWithEmoji, true, 0L));

        ObjectNode minNode = validCategoryNode();
        minNode.put("id", "a");
        minNode.put("name", "x");
        minNode.put("updatedAt", Long.MAX_VALUE);
        assertThat(V1RecordValidator.parseCategory(minNode))
                .isEqualTo(new V1Category("a", "x", false, Long.MAX_VALUE));
    }

    @Test
    void shouldRejectInvalidCategoryFieldsWithoutLeakingValues() {
        assertRejectsCategory(null, "record", null);
        assertRejectsCategory(JSON_MAPPER.createArrayNode(), "record", null);

        // id: missing, null, wrong type, empty, 65 chars, uppercase, NUL
        assertRejectsCategory(without(validCategoryNode(), "id"), "id", null);
        assertRejectsCategory(withNull(validCategoryNode(), "id"), "id", null);
        assertRejectsCategory(withInt(validCategoryNode(), "id", 123), "id", "123");
        assertRejectsCategory(withString(validCategoryNode(), "id", ""), "id", null);
        assertRejectsCategory(withString(validCategoryNode(), "id", "a".repeat(65)), "id", "a".repeat(65));
        assertRejectsCategory(withString(validCategoryNode(), "id", SENTINEL), "id", SENTINEL);
        assertRejectsCategory(withString(validCategoryNode(), "id", "abc\u0000def"), "id", "abc");

        // name: missing, null, wrong type, empty, 41 code points, NUL
        assertRejectsCategory(without(validCategoryNode(), "name"), "name", null);
        assertRejectsCategory(withNull(validCategoryNode(), "name"), "name", null);
        assertRejectsCategory(withInt(validCategoryNode(), "name", 42), "name", "42");
        assertRejectsCategory(withString(validCategoryNode(), "name", ""), "name", null);
        String tooLongName = SENTINEL + "x".repeat(41 - SENTINEL.length());
        assertRejectsCategory(withString(validCategoryNode(), "name", tooLongName), "name", SENTINEL);
        assertRejectsCategory(withString(validCategoryNode(), "name", SENTINEL + "\u0000"), "name", SENTINEL);

        // deleted: missing, null, wrong type
        assertRejectsCategory(without(validCategoryNode(), "deleted"), "deleted", null);
        assertRejectsCategory(withNull(validCategoryNode(), "deleted"), "deleted", null);
        assertRejectsCategory(withString(validCategoryNode(), "deleted", SENTINEL), "deleted", SENTINEL);

        // updatedAt: missing, null, wrong type, float, negative
        assertRejectsCategory(without(validCategoryNode(), "updatedAt"), "updatedAt", null);
        assertRejectsCategory(withNull(validCategoryNode(), "updatedAt"), "updatedAt", null);
        assertRejectsCategory(withString(validCategoryNode(), "updatedAt", SENTINEL), "updatedAt", SENTINEL);
        assertRejectsCategory(withDouble(validCategoryNode(), "updatedAt", 12.5), "updatedAt", "12.5");
        assertRejectsCategory(withLong(validCategoryNode(), "updatedAt", -1L), "updatedAt", "-1");
    }

    // --- Expense ---

    @Test
    void shouldParseValidExpenseAtSchemaEdgesAndIgnoreUnknownFields() {
        UUID id = UUID.randomUUID();
        String maxDesc = "\uD83D\uDE80".repeat(200);
        ObjectNode node = validExpenseNode(id);
        node.put("description", maxDesc);
        node.put("amountCents", V1ExpenseService.MAX_AMOUNT_CENTS);
        node.put("currency", "USD");
        node.put("categoryId", "custom-unknown-" + "a".repeat(49));
        node.put("day", "2026-02-28");
        node.put("deleted", true);
        node.put("updatedAt", 0L);
        node.put("extraField", 999);

        V1Expense parsed = V1RecordValidator.parseExpense(node);

        assertThat(parsed).isEqualTo(new V1Expense(
                id,
                maxDesc,
                V1ExpenseService.MAX_AMOUNT_CENTS,
                Currency.USD,
                "custom-unknown-" + "a".repeat(49),
                LocalDate.of(2026, 2, 28),
                true,
                0L
        ));
    }

    @Test
    void shouldRejectInvalidExpenseFieldsWithoutLeakingValues() {
        UUID id = UUID.randomUUID();
        assertRejectsExpense(null, "record", null);
        assertRejectsExpense(JSON_MAPPER.createArrayNode(), "record", null);

        // id
        assertRejectsExpense(without(validExpenseNode(id), "id"), "id", null);
        assertRejectsExpense(withNull(validExpenseNode(id), "id"), "id", null);
        assertRejectsExpense(withString(validExpenseNode(id), "id", SENTINEL), "id", SENTINEL);
        assertRejectsExpense(withString(validExpenseNode(id), "id", id + "\u0000"), "id", id.toString());

        // description
        assertRejectsExpense(without(validExpenseNode(id), "description"), "description", null);
        assertRejectsExpense(withNull(validExpenseNode(id), "description"), "description", null);
        assertRejectsExpense(withInt(validExpenseNode(id), "description", 7), "description", "7");
        assertRejectsExpense(withString(validExpenseNode(id), "description", ""), "description", null);
        assertRejectsExpense(withString(validExpenseNode(id), "description", SENTINEL + "a".repeat(201 - SENTINEL.length())), "description", SENTINEL);
        assertRejectsExpense(withString(validExpenseNode(id), "description", SENTINEL + "\u0000"), "description", SENTINEL);

        // amountCents
        assertRejectsExpense(without(validExpenseNode(id), "amountCents"), "amountCents", null);
        assertRejectsExpense(withNull(validExpenseNode(id), "amountCents"), "amountCents", null);
        assertRejectsExpense(withString(validExpenseNode(id), "amountCents", SENTINEL), "amountCents", SENTINEL);
        assertRejectsExpense(withDouble(validExpenseNode(id), "amountCents", 10.5), "amountCents", "10.5");
        assertRejectsExpense(withLong(validExpenseNode(id), "amountCents", 0L), "amountCents", "0");
        assertRejectsExpense(withLong(validExpenseNode(id), "amountCents", V1ExpenseService.MAX_AMOUNT_CENTS + 1), "amountCents", "99999999901");

        // currency
        assertRejectsExpense(without(validExpenseNode(id), "currency"), "currency", null);
        assertRejectsExpense(withNull(validExpenseNode(id), "currency"), "currency", null);
        assertRejectsExpense(withString(validExpenseNode(id), "currency", SENTINEL), "currency", SENTINEL);

        // categoryId
        assertRejectsExpense(without(validExpenseNode(id), "categoryId"), "categoryId", null);
        assertRejectsExpense(withNull(validExpenseNode(id), "categoryId"), "categoryId", null);
        assertRejectsExpense(withString(validExpenseNode(id), "categoryId", SENTINEL), "categoryId", SENTINEL);
        assertRejectsExpense(withString(validExpenseNode(id), "categoryId", "a".repeat(65)), "categoryId", "a".repeat(65));

        // day
        assertRejectsExpense(without(validExpenseNode(id), "day"), "day", null);
        assertRejectsExpense(withNull(validExpenseNode(id), "day"), "day", null);
        assertRejectsExpense(withString(validExpenseNode(id), "day", "2026-02-29"), "day", "2026-02-29");
        assertRejectsExpense(withString(validExpenseNode(id), "day", SENTINEL), "day", SENTINEL);

        // deleted & updatedAt
        assertRejectsExpense(withString(validExpenseNode(id), "deleted", SENTINEL), "deleted", SENTINEL);
        assertRejectsExpense(withLong(validExpenseNode(id), "updatedAt", -1L), "updatedAt", "-1");
    }

    // --- Subscription ---

    @Test
    void shouldParseValidSubscriptionAtSchemaEdgesIncluding200PlansAndIgnoreUnknownFields() {
        UUID id = UUID.randomUUID();
        ObjectNode node = validSubscriptionNode(id);
        node.put("name", "N".repeat(40));
        node.put("service", ""); // empty allowed
        node.put("account", ""); // empty allowed
        node.put("note", ""); // empty allowed
        node.put("ended", true);
        node.put("deleted", false);
        node.put("updatedAt", 0L);
        node.put("extraTop", "ignored");

        ArrayNode plans = JSON_MAPPER.createArrayNode();
        LocalDate baseDay = LocalDate.of(2026, 1, 1);
        for (int i = 0; i < 200; i++) {
            ObjectNode plan = validPlanNode(baseDay.plusDays(i).toString());
            if (i == 0) {
                plan.put("freeEvery", 2);
                plan.put("instalments", 1);
                plan.put("every", "month");
                plan.put("amountCents", 1L);
            } else if (i == 1) {
                plan.put("freeEvery", 12);
                plan.put("instalments", 120);
                plan.put("every", "year");
                plan.put("amountCents", V1ExpenseService.MAX_AMOUNT_CENTS);
                plan.put("currency", "USD");
                plan.put("paused", true);
            } else {
                plan.putNull("freeEvery");
                plan.putNull("instalments");
            }
            plan.put("unknownPlanField", true);
            plans.add(plan);
        }
        node.set("plans", plans);

        V1Subscription parsed = V1RecordValidator.parseSubscription(node);

        assertThat(parsed.id()).isEqualTo(id);
        assertThat(parsed.name()).isEqualTo("N".repeat(40));
        assertThat(parsed.service()).isEmpty();
        assertThat(parsed.account()).isEmpty();
        assertThat(parsed.note()).isEmpty();
        assertThat(parsed.plans()).hasSize(200);
        assertThat(parsed.plans().getFirst()).isEqualTo(new SubscriptionPlan(
                baseDay, false, 1L, Currency.ARS, PlanInterval.MONTH, baseDay, 2, 1
        ));
        assertThat(parsed.plans().get(1)).isEqualTo(new SubscriptionPlan(
                baseDay.plusDays(1), true, V1ExpenseService.MAX_AMOUNT_CENTS, Currency.USD, PlanInterval.YEAR, baseDay.plusDays(1), 12, 120
        ));
        assertThat(parsed.plans().get(2).freeEvery()).isNull();
        assertThat(parsed.plans().get(2).instalments()).isNull();
        assertThat(parsed.ended()).isTrue();
        assertThat(parsed.deleted()).isFalse();
        assertThat(parsed.updatedAt()).isEqualTo(0L);
    }

    @Test
    void shouldRejectInvalidSubscriptionTopLevelFieldsWithoutLeakingValues() {
        UUID id = UUID.randomUUID();
        assertRejectsSubscription(null, "record", null);
        assertRejectsSubscription(JSON_MAPPER.createArrayNode(), "record", null);

        assertRejectsSubscription(without(validSubscriptionNode(id), "id"), "id", null);
        assertRejectsSubscription(withString(validSubscriptionNode(id), "id", SENTINEL), "id", SENTINEL);

        assertRejectsSubscription(without(validSubscriptionNode(id), "name"), "name", null);
        assertRejectsSubscription(withString(validSubscriptionNode(id), "name", ""), "name", null);
        assertRejectsSubscription(withString(validSubscriptionNode(id), "name", SENTINEL + "a".repeat(41 - SENTINEL.length())), "name", SENTINEL);
        assertRejectsSubscription(withString(validSubscriptionNode(id), "name", SENTINEL + "\u0000"), "name", SENTINEL);

        assertRejectsSubscription(without(validSubscriptionNode(id), "service"), "service", null);
        assertRejectsSubscription(withNull(validSubscriptionNode(id), "service"), "service", null);
        assertRejectsSubscription(withString(validSubscriptionNode(id), "service", "s".repeat(21)), "service", "s".repeat(21));
        assertRejectsSubscription(withString(validSubscriptionNode(id), "service", "s\u0000"), "service", "s\u0000");

        assertRejectsSubscription(without(validSubscriptionNode(id), "account"), "account", null);
        assertRejectsSubscription(withNull(validSubscriptionNode(id), "account"), "account", null);
        assertRejectsSubscription(withString(validSubscriptionNode(id), "account", SENTINEL + "a".repeat(41 - SENTINEL.length())), "account", SENTINEL);
        assertRejectsSubscription(withString(validSubscriptionNode(id), "account", SENTINEL + "\u0000"), "account", SENTINEL);

        assertRejectsSubscription(without(validSubscriptionNode(id), "note"), "note", null);
        assertRejectsSubscription(withNull(validSubscriptionNode(id), "note"), "note", null);
        assertRejectsSubscription(withString(validSubscriptionNode(id), "note", SENTINEL + "a".repeat(201 - SENTINEL.length())), "note", SENTINEL);
        assertRejectsSubscription(withString(validSubscriptionNode(id), "note", SENTINEL + "\u0000"), "note", SENTINEL);

        assertRejectsSubscription(without(validSubscriptionNode(id), "created"), "created", null);
        assertRejectsSubscription(withString(validSubscriptionNode(id), "created", "2026-02-29"), "created", "2026-02-29");
        assertRejectsSubscription(withString(validSubscriptionNode(id), "created", SENTINEL), "created", SENTINEL);

        assertRejectsSubscription(without(validSubscriptionNode(id), "ended"), "ended", null);
        assertRejectsSubscription(withString(validSubscriptionNode(id), "ended", SENTINEL), "ended", SENTINEL);

        assertRejectsSubscription(without(validSubscriptionNode(id), "deleted"), "deleted", null);
        assertRejectsSubscription(withString(validSubscriptionNode(id), "deleted", SENTINEL), "deleted", SENTINEL);

        assertRejectsSubscription(without(validSubscriptionNode(id), "updatedAt"), "updatedAt", null);
        assertRejectsSubscription(withLong(validSubscriptionNode(id), "updatedAt", -1L), "updatedAt", "-1");
    }

    @Test
    void shouldRejectInvalidSubscriptionPlansAndReportIndexedFieldPaths() {
        UUID id = UUID.randomUUID();

        // Missing, null, non-array, empty, 201
        assertRejectsSubscription(without(validSubscriptionNode(id), "plans"), "plans", null);
        assertRejectsSubscription(withNull(validSubscriptionNode(id), "plans"), "plans", null);
        assertRejectsSubscription(withString(validSubscriptionNode(id), "plans", SENTINEL), "plans", SENTINEL);

        ObjectNode emptyPlans = validSubscriptionNode(id);
        emptyPlans.set("plans", JSON_MAPPER.createArrayNode());
        assertRejectsSubscription(emptyPlans, "plans", null);

        ObjectNode tooManyPlans = validSubscriptionNode(id);
        ArrayNode arr201 = JSON_MAPPER.createArrayNode();
        LocalDate base = LocalDate.of(2026, 1, 1);
        for (int i = 0; i < 201; i++) {
            arr201.add(validPlanNode(base.plusDays(i).toString()));
        }
        tooManyPlans.set("plans", arr201);
        assertRejectsSubscription(tooManyPlans, "plans", null);

        // Non-object plan element at index 1
        ObjectNode nonObjectPlan = validSubscriptionNode(id);
        ((ArrayNode) nonObjectPlan.get("plans")).add(SENTINEL);
        assertRejectsSubscription(nonObjectPlan, "plans[1]", SENTINEL);

        // Repeated `from` at index 2 -> plans[2].from
        ObjectNode repeatedFrom = validSubscriptionNode(id);
        ArrayNode repPlans = JSON_MAPPER.createArrayNode();
        repPlans.add(validPlanNode("2026-01-01"));
        repPlans.add(validPlanNode("2026-02-01"));
        repPlans.add(validPlanNode("2026-02-01"));
        repeatedFrom.set("plans", repPlans);
        assertRejectsSubscription(repeatedFrom, "plans[2].from", "2026-02-01");

        // Unordered `from` at index 2 -> plans[2].from
        ObjectNode unorderedFrom = validSubscriptionNode(id);
        ArrayNode unordPlans = JSON_MAPPER.createArrayNode();
        unordPlans.add(validPlanNode("2026-01-01"));
        unordPlans.add(validPlanNode("2026-03-01"));
        unordPlans.add(validPlanNode("2026-02-15"));
        unorderedFrom.set("plans", unordPlans);
        assertRejectsSubscription(unorderedFrom, "plans[2].from", "2026-02-15");

        // Plan field checks at index 0
        assertRejectsPlanField(id, without(validPlanNode("2026-01-01"), "from"), "plans[0].from", null);
        assertRejectsPlanField(id, withString(validPlanNode("2026-01-01"), "from", SENTINEL), "plans[0].from", SENTINEL);

        assertRejectsPlanField(id, without(validPlanNode("2026-01-01"), "paused"), "plans[0].paused", null);
        assertRejectsPlanField(id, withString(validPlanNode("2026-01-01"), "paused", SENTINEL), "plans[0].paused", SENTINEL);

        assertRejectsPlanField(id, without(validPlanNode("2026-01-01"), "amountCents"), "plans[0].amountCents", null);
        assertRejectsPlanField(id, withLong(validPlanNode("2026-01-01"), "amountCents", 0L), "plans[0].amountCents", null);
        assertRejectsPlanField(id, withLong(validPlanNode("2026-01-01"), "amountCents", V1ExpenseService.MAX_AMOUNT_CENTS + 1), "plans[0].amountCents", "99999999901");

        assertRejectsPlanField(id, without(validPlanNode("2026-01-01"), "currency"), "plans[0].currency", null);
        assertRejectsPlanField(id, withString(validPlanNode("2026-01-01"), "currency", SENTINEL), "plans[0].currency", SENTINEL);

        assertRejectsPlanField(id, without(validPlanNode("2026-01-01"), "every"), "plans[0].every", null);
        assertRejectsPlanField(id, withString(validPlanNode("2026-01-01"), "every", SENTINEL), "plans[0].every", SENTINEL);

        assertRejectsPlanField(id, without(validPlanNode("2026-01-01"), "start"), "plans[0].start", null);
        assertRejectsPlanField(id, withString(validPlanNode("2026-01-01"), "start", SENTINEL), "plans[0].start", SENTINEL);

        // freeEvery: required (key must exist), nullable, 2..12
        assertRejectsPlanField(id, without(validPlanNode("2026-01-01"), "freeEvery"), "plans[0].freeEvery", null);
        assertRejectsPlanField(id, withInt(validPlanNode("2026-01-01"), "freeEvery", 1), "plans[0].freeEvery", null);
        assertRejectsPlanField(id, withInt(validPlanNode("2026-01-01"), "freeEvery", 13), "plans[0].freeEvery", "13");
        assertRejectsPlanField(id, withString(validPlanNode("2026-01-01"), "freeEvery", SENTINEL), "plans[0].freeEvery", SENTINEL);
        assertRejectsPlanField(id, withDouble(validPlanNode("2026-01-01"), "freeEvery", 3.5), "plans[0].freeEvery", "3.5");

        // instalments: required (key must exist), nullable, 1..120
        assertRejectsPlanField(id, without(validPlanNode("2026-01-01"), "instalments"), "plans[0].instalments", null);
        assertRejectsPlanField(id, withInt(validPlanNode("2026-01-01"), "instalments", 0), "plans[0].instalments", null);
        assertRejectsPlanField(id, withInt(validPlanNode("2026-01-01"), "instalments", 121), "plans[0].instalments", "121");
        assertRejectsPlanField(id, withString(validPlanNode("2026-01-01"), "instalments", SENTINEL), "plans[0].instalments", SENTINEL);
        assertRejectsPlanField(id, withDouble(validPlanNode("2026-01-01"), "instalments", 6.5), "plans[0].instalments", "6.5");
    }

    @Test
    void shouldRejectUnpairedUtf16SurrogatesInEveryTextField() {
        UUID id = UUID.randomUUID();
        String high = "bad\uD800val";
        String low = "bad\uDC00val";
        String reversed = "\uDC00\uD800";

        // Category name
        assertRejectsCategory(withString(validCategoryNode(), "name", high), "name", "bad");
        assertRejectsCategory(withString(validCategoryNode(), "name", low), "name", "bad");
        assertRejectsCategory(withString(validCategoryNode(), "name", reversed), "name", null);

        // Expense description
        assertRejectsExpense(withString(validExpenseNode(id), "description", high), "description", "bad");
        assertRejectsExpense(withString(validExpenseNode(id), "description", low), "description", "bad");

        // Subscription text fields
        assertRejectsSubscription(withString(validSubscriptionNode(id), "name", high), "name", "bad");
        assertRejectsSubscription(withString(validSubscriptionNode(id), "service", low), "service", "bad");
        assertRejectsSubscription(withString(validSubscriptionNode(id), "account", high), "account", "bad");
        assertRejectsSubscription(withString(validSubscriptionNode(id), "note", low), "note", "bad");
    }

    private static void assertRejectsCategory(JsonNode node, String expectedField, String forbiddenValue) {
        var assertion = assertThatThrownBy(() -> V1RecordValidator.parseCategory(node))
                .isInstanceOf(V1ValidationException.class)
                .hasMessageContaining(expectedField);
        if (forbiddenValue != null) {
            assertion.hasMessageNotContaining(forbiddenValue);
        }
    }

    private static void assertRejectsExpense(JsonNode node, String expectedField, String forbiddenValue) {
        var assertion = assertThatThrownBy(() -> V1RecordValidator.parseExpense(node))
                .isInstanceOf(V1ValidationException.class)
                .hasMessageContaining(expectedField);
        if (forbiddenValue != null) {
            assertion.hasMessageNotContaining(forbiddenValue);
        }
    }

    private static void assertRejectsSubscription(JsonNode node, String expectedField, String forbiddenValue) {
        var assertion = assertThatThrownBy(() -> V1RecordValidator.parseSubscription(node))
                .isInstanceOf(V1ValidationException.class)
                .hasMessageContaining(expectedField);
        if (forbiddenValue != null) {
            assertion.hasMessageNotContaining(forbiddenValue);
        }
    }

    private static void assertRejectsPlanField(UUID id, ObjectNode planNode, String expectedField, String forbiddenValue) {
        ObjectNode sub = validSubscriptionNode(id);
        ArrayNode plans = JSON_MAPPER.createArrayNode();
        plans.add(planNode);
        sub.set("plans", plans);
        assertRejectsSubscription(sub, expectedField, forbiddenValue);
    }

    private static ObjectNode validCategoryNode() {
        ObjectNode node = JSON_MAPPER.createObjectNode();
        node.put("id", "comida");
        node.put("name", "Comida");
        node.put("deleted", false);
        node.put("updatedAt", 1000L);
        return node;
    }

    private static ObjectNode validExpenseNode(UUID id) {
        ObjectNode node = JSON_MAPPER.createObjectNode();
        node.put("id", id.toString());
        node.put("description", "Coffee");
        node.put("amountCents", 1500L);
        node.put("currency", "ARS");
        node.put("categoryId", "comida");
        node.put("day", "2026-03-15");
        node.put("deleted", false);
        node.put("updatedAt", 1000L);
        return node;
    }

    private static ObjectNode validSubscriptionNode(UUID id) {
        ObjectNode node = JSON_MAPPER.createObjectNode();
        node.put("id", id.toString());
        node.put("name", "Netflix");
        node.put("service", "netflix");
        node.put("account", "Visa");
        node.put("note", "Family");
        ArrayNode plans = JSON_MAPPER.createArrayNode();
        plans.add(validPlanNode("2026-01-01"));
        node.set("plans", plans);
        node.put("created", "2026-01-01");
        node.put("ended", false);
        node.put("deleted", false);
        node.put("updatedAt", 1000L);
        return node;
    }

    private static ObjectNode validPlanNode(String from) {
        ObjectNode plan = JSON_MAPPER.createObjectNode();
        plan.put("from", from);
        plan.put("paused", false);
        plan.put("amountCents", 500000L);
        plan.put("currency", "ARS");
        plan.put("every", "month");
        plan.put("start", from);
        plan.putNull("freeEvery");
        plan.putNull("instalments");
        return plan;
    }

    private static ObjectNode without(ObjectNode node, String field) {
        node.remove(field);
        return node;
    }

    private static ObjectNode withNull(ObjectNode node, String field) {
        node.putNull(field);
        return node;
    }

    private static ObjectNode withString(ObjectNode node, String field, String value) {
        node.put(field, value);
        return node;
    }

    private static ObjectNode withInt(ObjectNode node, String field, int value) {
        node.put(field, value);
        return node;
    }

    private static ObjectNode withLong(ObjectNode node, String field, long value) {
        node.put(field, value);
        return node;
    }

    private static ObjectNode withDouble(ObjectNode node, String field, double value) {
        node.put(field, value);
        return node;
    }
}
