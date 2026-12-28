package dio.budgeting.application.v1;

import dio.budgeting.application.port.in.V1SubscriptionUseCase;
import dio.budgeting.application.port.out.TransactionRunner;
import dio.budgeting.domain.subscription.SubscriptionCharge;
import dio.budgeting.domain.subscription.SubscriptionChargeCalculator;
import dio.budgeting.domain.subscription.UserSubscriptionRepository;
import dio.budgeting.domain.subscription.V1Subscription;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;

public class V1SubscriptionService implements V1SubscriptionUseCase {

    public static final int MAX_CHARGE_RANGE_DAYS = 800;

    private static final Comparator<V1Subscription> SUBSCRIPTION_ORDER = Comparator
            .comparing(V1Subscription::created)
            .thenComparing(subscription -> subscription.id().toString());

    private static final Comparator<SubscriptionCharge> CHARGE_ORDER = Comparator
            .comparing(SubscriptionCharge::day)
            .thenComparing(charge -> charge.subscriptionId().toString());

    private final UserSubscriptionRepository subscriptionRepository;
    private final TransactionRunner transactionRunner;

    public V1SubscriptionService(UserSubscriptionRepository subscriptionRepository,
                                 TransactionRunner transactionRunner) {
        this.subscriptionRepository = subscriptionRepository;
        this.transactionRunner = transactionRunner;
    }

    @Override
    public List<V1Subscription> list(Long ownerId) {
        return transactionRunner.executeReadOnly(() ->
                subscriptionRepository.findActiveByOwnerId(ownerId).stream()
                        .filter(subscription -> !subscription.deleted())
                        .sorted(SUBSCRIPTION_ORDER)
                        .toList()
        );
    }

    @Override
    public List<SubscriptionCharge> listCharges(Long ownerId, LocalDate from, LocalDate to) {
        if (from.isAfter(to)) {
            return List.of();
        }
        if (ChronoUnit.DAYS.between(from, to) >= MAX_CHARGE_RANGE_DAYS) {
            throw new IllegalArgumentException(
                    "Range between from and to must not exceed " + MAX_CHARGE_RANGE_DAYS + " days"
            );
        }
        return transactionRunner.executeReadOnly(() ->
                subscriptionRepository.findActiveByOwnerId(ownerId).stream()
                        .filter(subscription -> !subscription.deleted())
                        .flatMap(subscription -> SubscriptionChargeCalculator.calculate(subscription, from, to).stream())
                        .sorted(CHARGE_ORDER)
                        .toList()
        );
    }
}
