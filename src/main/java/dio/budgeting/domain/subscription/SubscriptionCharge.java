package dio.budgeting.domain.subscription;

import dio.budgeting.domain.Currency;

import java.time.LocalDate;
import java.util.UUID;

public record SubscriptionCharge(
        UUID subscriptionId,
        String name,
        LocalDate day,
        long amountCents,
        Currency currency,
        Integer instalmentsLeft
) {
}
