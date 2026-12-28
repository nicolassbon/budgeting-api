package dio.budgeting.application.port.in;

import dio.budgeting.domain.subscription.SubscriptionCharge;
import dio.budgeting.domain.subscription.V1Subscription;

import java.time.LocalDate;
import java.util.List;

public interface V1SubscriptionUseCase {
    List<V1Subscription> list(Long ownerId);

    List<SubscriptionCharge> listCharges(Long ownerId, LocalDate from, LocalDate to);
}
