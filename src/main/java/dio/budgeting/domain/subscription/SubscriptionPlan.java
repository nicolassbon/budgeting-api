package dio.budgeting.domain.subscription;

import dio.budgeting.domain.Currency;

import java.time.LocalDate;

public record SubscriptionPlan(
        LocalDate from,
        boolean paused,
        long amountCents,
        Currency currency,
        PlanInterval every,
        LocalDate start,
        Integer freeEvery,
        Integer instalments
) {
}
