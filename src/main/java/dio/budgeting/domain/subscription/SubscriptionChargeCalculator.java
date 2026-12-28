package dio.budgeting.domain.subscription;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

public final class SubscriptionChargeCalculator {

    private SubscriptionChargeCalculator() {
    }

    public static List<SubscriptionCharge> calculate(V1Subscription subscription, LocalDate from, LocalDate to) {
        if (subscription.deleted() || from.isAfter(to) || subscription.plans().isEmpty()) {
            return List.of();
        }

        List<SubscriptionPlan> plans = subscription.plans();
        List<SubscriptionCharge> charges = new ArrayList<>();

        for (int i = 0; i < plans.size(); i++) {
            SubscriptionPlan plan = plans.get(i);
            if (plan.paused()) {
                continue;
            }

            LocalDate windowStart = from.isAfter(plan.from()) ? from : plan.from();
            LocalDate windowEnd = to;
            if (i + 1 < plans.size()) {
                LocalDate planEnd = plans.get(i + 1).from().minusDays(1);
                if (planEnd.isBefore(windowEnd)) {
                    windowEnd = planEnd;
                }
            }
            if (windowStart.isAfter(windowEnd)) {
                continue;
            }

            LocalDate start = plan.start();
            if (start.isAfter(windowEnd)) {
                continue;
            }

            LocalDate effectiveStart = windowStart.isAfter(start) ? windowStart : start;
            long k = initialChargeIndex(start, effectiveStart, plan.every());
            LocalDate chargeDay = chargeDay(start, k, plan.every());
            if (chargeDay.isBefore(effectiveStart)) {
                k++;
                chargeDay = chargeDay(start, k, plan.every());
            }

            Integer instalments = plan.instalments();
            Integer freeEvery = plan.freeEvery();
            while (!chargeDay.isAfter(windowEnd)) {
                if (instalments != null && k >= instalments) {
                    break;
                }
                boolean free = freeEvery != null && (k + 1) % freeEvery == 0;
                if (!free) {
                    Integer instalmentsLeft = instalments == null ? null : (int) (instalments - k);
                    charges.add(new SubscriptionCharge(
                            subscription.id(),
                            subscription.name(),
                            chargeDay,
                            plan.amountCents(),
                            plan.currency(),
                            instalmentsLeft
                    ));
                }
                k++;
                chargeDay = chargeDay(start, k, plan.every());
            }
        }

        return charges;
    }

    private static long initialChargeIndex(LocalDate start, LocalDate effectiveStart, PlanInterval every) {
        return switch (every) {
            case MONTH -> Math.max(
                    0L,
                    (long) (effectiveStart.getYear() - start.getYear()) * 12L
                            + (effectiveStart.getMonthValue() - start.getMonthValue())
            );
            case YEAR -> Math.max(0L, (long) effectiveStart.getYear() - start.getYear());
        };
    }

    private static LocalDate chargeDay(LocalDate start, long index, PlanInterval every) {
        return switch (every) {
            case MONTH -> start.plusMonths(index);
            case YEAR -> start.plusYears(index);
        };
    }
}
