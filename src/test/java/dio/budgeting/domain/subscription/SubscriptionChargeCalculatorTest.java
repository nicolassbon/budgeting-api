package dio.budgeting.domain.subscription;

import dio.budgeting.domain.Currency;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class SubscriptionChargeCalculatorTest {

    private static final Path CHARGE_CASES_PATH = Path.of("docs/contract/charge-cases.json");
    private static final JsonMapper JSON_MAPPER = JsonMapper.builder().build();

    @TestFactory
    Stream<DynamicTest> shouldMatchEveryContractChargeCase() throws IOException {
        JsonNode root = JSON_MAPPER.readTree(Files.readString(CHARGE_CASES_PATH));
        assertThat(root.isArray()).isTrue();
        assertThat(root.size()).isGreaterThan(0);

        List<DynamicTest> tests = new ArrayList<>();
        for (JsonNode testCase : root) {
            String name = testCase.get("name").asString();
            LocalDate from = LocalDate.parse(testCase.get("from").asString());
            LocalDate to = LocalDate.parse(testCase.get("to").asString());
            V1Subscription subscription = parseSubscription(testCase.get("subscription"));
            List<SubscriptionCharge> expected = parseCharges(testCase.get("charges"));

            tests.add(DynamicTest.dynamicTest(name, () -> {
                List<SubscriptionCharge> actual = SubscriptionChargeCalculator.calculate(subscription, from, to);
                assertThat(actual).containsExactlyElementsOf(expected);
            }));
        }
        return tests.stream();
    }

    @Test
    void shouldJumpOverCenturiesForMonthlySubscriptionWithFreeEvery() {
        UUID id = UUID.fromString("00000000-0000-4000-8000-000000000101");
        // 1700-01-15 to 2026-01-15 is 326 * 12 = 3912 months -> k=3912 -> 1-based 3913 % 3 == 1 (paid)
        // k=3913 (2026-02-15) -> 3914 % 3 == 2 (paid)
        // k=3914 (2026-03-15) -> 3915 % 3 == 0 (free)
        // k=3915 (2026-04-15) -> 3916 % 3 == 1 (paid)
        SubscriptionPlan plan = new SubscriptionPlan(
                LocalDate.of(1700, 1, 1),
                false,
                5000L,
                Currency.ARS,
                PlanInterval.MONTH,
                LocalDate.of(1700, 1, 15),
                3,
                null
        );
        V1Subscription subscription = new V1Subscription(
                id, "Old Monthly", "", "", "", List.of(plan), LocalDate.of(1700, 1, 1), false, false, 1L
        );

        List<SubscriptionCharge> charges = SubscriptionChargeCalculator.calculate(
                subscription,
                LocalDate.of(2026, 1, 1),
                LocalDate.of(2026, 4, 30)
        );

        assertThat(charges).containsExactly(
                new SubscriptionCharge(id, "Old Monthly", LocalDate.of(2026, 1, 15), 5000L, Currency.ARS, null),
                new SubscriptionCharge(id, "Old Monthly", LocalDate.of(2026, 2, 15), 5000L, Currency.ARS, null),
                new SubscriptionCharge(id, "Old Monthly", LocalDate.of(2026, 4, 15), 5000L, Currency.ARS, null)
        );
    }

    @Test
    void shouldJumpOverCenturiesForYearlySubscriptionWithFreeEvery() {
        UUID id = UUID.fromString("00000000-0000-4000-8000-000000000102");
        // 1704-02-29 (leap year) to 2026 is k=322 -> 1-based 323 % 2 == 1 (paid, 2026-02-28)
        // k=323 -> 324 % 2 == 0 (free, 2027)
        // k=324 -> 325 % 2 == 1 (paid, 2028-02-29)
        SubscriptionPlan plan = new SubscriptionPlan(
                LocalDate.of(1704, 1, 1),
                false,
                12000L,
                Currency.USD,
                PlanInterval.YEAR,
                LocalDate.of(1704, 2, 29),
                2,
                null
        );
        V1Subscription subscription = new V1Subscription(
                id, "Old Yearly", "", "", "", List.of(plan), LocalDate.of(1704, 1, 1), false, false, 1L
        );

        List<SubscriptionCharge> charges = SubscriptionChargeCalculator.calculate(
                subscription,
                LocalDate.of(2026, 1, 1),
                LocalDate.of(2028, 12, 31)
        );

        assertThat(charges).containsExactly(
                new SubscriptionCharge(id, "Old Yearly", LocalDate.of(2026, 2, 28), 12000L, Currency.USD, null),
                new SubscriptionCharge(id, "Old Yearly", LocalDate.of(2028, 2, 29), 12000L, Currency.USD, null)
        );
    }

    @Test
    void shouldReturnEmptyWhenInstalmentsFinishedCenturiesBeforeRange() {
        UUID id = UUID.fromString("00000000-0000-4000-8000-000000000103");
        SubscriptionPlan plan = new SubscriptionPlan(
                LocalDate.of(1700, 1, 1),
                false,
                5000L,
                Currency.ARS,
                PlanInterval.MONTH,
                LocalDate.of(1700, 1, 10),
                null,
                12
        );
        V1Subscription subscription = new V1Subscription(
                id, "Finished", "", "", "", List.of(plan), LocalDate.of(1700, 1, 1), false, false, 1L
        );

        List<SubscriptionCharge> charges = SubscriptionChargeCalculator.calculate(
                subscription,
                LocalDate.of(2026, 1, 1),
                LocalDate.of(2026, 12, 31)
        );

        assertThat(charges).isEmpty();
    }

    @Test
    void shouldReturnEmptyWhenStartIsAfterRange() {
        UUID id = UUID.fromString("00000000-0000-4000-8000-000000000104");
        SubscriptionPlan plan = new SubscriptionPlan(
                LocalDate.of(2026, 1, 1),
                false,
                5000L,
                Currency.ARS,
                PlanInterval.MONTH,
                LocalDate.of(2027, 1, 1),
                null,
                null
        );
        V1Subscription subscription = new V1Subscription(
                id, "Future", "", "", "", List.of(plan), LocalDate.of(2026, 1, 1), false, false, 1L
        );

        List<SubscriptionCharge> charges = SubscriptionChargeCalculator.calculate(
                subscription,
                LocalDate.of(2026, 1, 1),
                LocalDate.of(2026, 12, 31)
        );

        assertThat(charges).isEmpty();
    }

    @Test
    void shouldHandleRangesReaching9999WithoutOverflow() {
        UUID monthlyId = UUID.fromString("00000000-0000-4000-8000-000000000105");
        SubscriptionPlan monthlyPlan = new SubscriptionPlan(
                LocalDate.of(9999, 1, 1),
                false,
                1000L,
                Currency.ARS,
                PlanInterval.MONTH,
                LocalDate.of(9999, 10, 31),
                null,
                null
        );
        V1Subscription monthly = new V1Subscription(
                monthlyId, "End of Time Monthly", "", "", "", List.of(monthlyPlan), LocalDate.of(9999, 1, 1), false, false, 1L
        );

        List<SubscriptionCharge> monthlyCharges = SubscriptionChargeCalculator.calculate(
                monthly,
                LocalDate.of(9999, 10, 1),
                LocalDate.of(9999, 12, 31)
        );

        assertThat(monthlyCharges).containsExactly(
                new SubscriptionCharge(monthlyId, "End of Time Monthly", LocalDate.of(9999, 10, 31), 1000L, Currency.ARS, null),
                new SubscriptionCharge(monthlyId, "End of Time Monthly", LocalDate.of(9999, 11, 30), 1000L, Currency.ARS, null),
                new SubscriptionCharge(monthlyId, "End of Time Monthly", LocalDate.of(9999, 12, 31), 1000L, Currency.ARS, null)
        );

        UUID yearlyId = UUID.fromString("00000000-0000-4000-8000-000000000106");
        SubscriptionPlan yearlyPlan = new SubscriptionPlan(
                LocalDate.of(9998, 1, 1),
                false,
                2000L,
                Currency.USD,
                PlanInterval.YEAR,
                LocalDate.of(9998, 12, 31),
                null,
                null
        );
        V1Subscription yearly = new V1Subscription(
                yearlyId, "End of Time Yearly", "", "", "", List.of(yearlyPlan), LocalDate.of(9998, 1, 1), false, false, 1L
        );

        List<SubscriptionCharge> yearlyCharges = SubscriptionChargeCalculator.calculate(
                yearly,
                LocalDate.of(9998, 12, 31),
                LocalDate.of(9999, 12, 31)
        );

        assertThat(yearlyCharges).containsExactly(
                new SubscriptionCharge(yearlyId, "End of Time Yearly", LocalDate.of(9998, 12, 31), 2000L, Currency.USD, null),
                new SubscriptionCharge(yearlyId, "End of Time Yearly", LocalDate.of(9999, 12, 31), 2000L, Currency.USD, null)
        );
    }

    @Test
    void shouldReturnEmptyForDeletedSubscription() {
        UUID id = UUID.fromString("00000000-0000-4000-8000-000000000107");
        SubscriptionPlan plan = new SubscriptionPlan(
                LocalDate.of(2026, 1, 1),
                false,
                5000L,
                Currency.ARS,
                PlanInterval.MONTH,
                LocalDate.of(2026, 1, 10),
                null,
                null
        );
        V1Subscription deleted = new V1Subscription(
                id, "Deleted", "", "", "", List.of(plan), LocalDate.of(2026, 1, 1), false, true, 1L
        );

        assertThat(SubscriptionChargeCalculator.calculate(
                deleted, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31)
        )).isEmpty();
    }

    private static V1Subscription parseSubscription(JsonNode node) {
        List<SubscriptionPlan> plans = new ArrayList<>();
        for (JsonNode planNode : node.get("plans")) {
            plans.add(new SubscriptionPlan(
                    LocalDate.parse(planNode.get("from").asString()),
                    planNode.get("paused").booleanValue(),
                    planNode.get("amountCents").longValue(),
                    Currency.valueOf(planNode.get("currency").asString()),
                    PlanInterval.fromWireValue(planNode.get("every").asString()),
                    LocalDate.parse(planNode.get("start").asString()),
                    planNode.get("freeEvery").isNull() ? null : planNode.get("freeEvery").intValue(),
                    planNode.get("instalments").isNull() ? null : planNode.get("instalments").intValue()
            ));
        }
        return new V1Subscription(
                UUID.fromString(node.get("id").asString()),
                node.get("name").asString(),
                node.get("service").asString(),
                node.get("account").asString(),
                node.get("note").asString(),
                plans,
                LocalDate.parse(node.get("created").asString()),
                node.get("ended").booleanValue(),
                node.get("deleted").booleanValue(),
                node.get("updatedAt").longValue()
        );
    }

    private static List<SubscriptionCharge> parseCharges(JsonNode chargesNode) {
        List<SubscriptionCharge> charges = new ArrayList<>();
        for (JsonNode node : chargesNode) {
            charges.add(new SubscriptionCharge(
                    UUID.fromString(node.get("subscriptionId").asString()),
                    node.get("name").asString(),
                    LocalDate.parse(node.get("day").asString()),
                    node.get("amountCents").longValue(),
                    Currency.valueOf(node.get("currency").asString()),
                    node.get("instalmentsLeft").isNull() ? null : node.get("instalmentsLeft").intValue()
            ));
        }
        return charges;
    }
}
