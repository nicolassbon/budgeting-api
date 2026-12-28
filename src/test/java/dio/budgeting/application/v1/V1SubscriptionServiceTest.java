package dio.budgeting.application.v1;

import dio.budgeting.application.port.out.TransactionRunner;
import dio.budgeting.domain.Currency;
import dio.budgeting.domain.subscription.PlanInterval;
import dio.budgeting.domain.subscription.SubscriptionCharge;
import dio.budgeting.domain.subscription.SubscriptionPlan;
import dio.budgeting.domain.subscription.UserSubscriptionRepository;
import dio.budgeting.domain.subscription.V1Subscription;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class V1SubscriptionServiceTest {

    // UUID.compareTo is signed: 80000000-... < 00000000-... in UUID.compareTo,
    // but as lowercase text "00000000-..." < "80000000-...".
    private static final UUID LOW_TEXT_UUID = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID HIGH_TEXT_UUID = UUID.fromString("80000000-0000-4000-8000-000000000001");

    @Test
    void shouldListNonDeletedSubscriptionsOrderedByCreatedThenIdAsLowercaseText() {
        assertThat(HIGH_TEXT_UUID.compareTo(LOW_TEXT_UUID)).isLessThan(0);

        InMemoryUserSubscriptionRepository repo = new InMemoryUserSubscriptionRepository();
        V1SubscriptionService service = new V1SubscriptionService(repo, new DirectTransactionRunner());

        V1Subscription highIdSameDay = subscription(HIGH_TEXT_UUID, "High", LocalDate.of(2026, 2, 1), false, false);
        V1Subscription lowIdSameDay = subscription(LOW_TEXT_UUID, "Low", LocalDate.of(2026, 2, 1), true, false);
        V1Subscription earlier = subscription(UUID.fromString("ffffffff-0000-4000-8000-000000000001"), "Earlier", LocalDate.of(2026, 1, 1), false, false);
        V1Subscription deleted = subscription(UUID.fromString("00000000-0000-4000-8000-000000000099"), "Deleted", LocalDate.of(2025, 1, 1), false, true);
        V1Subscription otherOwnerSameId = subscription(LOW_TEXT_UUID, "Other", LocalDate.of(2025, 1, 1), false, false);

        repo.add(1L, highIdSameDay);
        repo.add(1L, lowIdSameDay);
        repo.add(1L, earlier);
        repo.add(1L, deleted);
        repo.add(2L, otherOwnerSameId);

        List<V1Subscription> result = service.list(1L);

        assertThat(result).containsExactly(earlier, lowIdSameDay, highIdSameDay);
        assertThat(service.list(99L)).isEmpty();
    }

    @Test
    void shouldListChargesOrderedByDayThenSubscriptionIdAsLowercaseText() {
        assertThat(HIGH_TEXT_UUID.compareTo(LOW_TEXT_UUID)).isLessThan(0);

        InMemoryUserSubscriptionRepository repo = new InMemoryUserSubscriptionRepository();
        V1SubscriptionService service = new V1SubscriptionService(repo, new DirectTransactionRunner());

        repo.add(1L, subscription(HIGH_TEXT_UUID, "High", LocalDate.of(2026, 1, 1), false, false));
        repo.add(1L, subscription(LOW_TEXT_UUID, "Low", LocalDate.of(2026, 1, 1), false, false));
        repo.add(1L, subscription(UUID.fromString("00000000-0000-4000-8000-000000000002"), "Deleted", LocalDate.of(2026, 1, 1), false, true));

        List<SubscriptionCharge> charges = service.listCharges(
                1L,
                LocalDate.of(2026, 1, 10),
                LocalDate.of(2026, 2, 10)
        );

        assertThat(charges).containsExactly(
                new SubscriptionCharge(LOW_TEXT_UUID, "Low", LocalDate.of(2026, 1, 10), 1000L, Currency.ARS, null),
                new SubscriptionCharge(HIGH_TEXT_UUID, "High", LocalDate.of(2026, 1, 10), 1000L, Currency.ARS, null),
                new SubscriptionCharge(LOW_TEXT_UUID, "Low", LocalDate.of(2026, 2, 10), 1000L, Currency.ARS, null),
                new SubscriptionCharge(HIGH_TEXT_UUID, "High", LocalDate.of(2026, 2, 10), 1000L, Currency.ARS, null)
        );
    }

    @Test
    void shouldEnforceRangeBoundsAndReturnEmptyWhenFromIsAfterTo() {
        InMemoryUserSubscriptionRepository repo = new InMemoryUserSubscriptionRepository();
        V1SubscriptionService service = new V1SubscriptionService(repo, new DirectTransactionRunner());
        repo.add(1L, subscription(LOW_TEXT_UUID, "Sub", LocalDate.of(2026, 1, 1), false, false));

        assertThat(service.listCharges(1L, LocalDate.of(2026, 2, 1), LocalDate.of(2026, 1, 1))).isEmpty();

        LocalDate from = LocalDate.of(2026, 1, 1);
        assertThat(service.listCharges(1L, from, from.plusDays(799))).isNotEmpty();

        assertThatThrownBy(() -> service.listCharges(1L, from, from.plusDays(800)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("800");
    }

    private static V1Subscription subscription(UUID id, String name, LocalDate created, boolean ended, boolean deleted) {
        SubscriptionPlan plan = new SubscriptionPlan(
                LocalDate.of(2026, 1, 1),
                false,
                1000L,
                Currency.ARS,
                PlanInterval.MONTH,
                LocalDate.of(2026, 1, 10),
                null,
                null
        );
        return new V1Subscription(id, name, "", "", "", List.of(plan), created, ended, deleted, 1L);
    }

    private static final class DirectTransactionRunner implements TransactionRunner {
        @Override
        public <T> T execute(Supplier<T> action) {
            return action.get();
        }

        @Override
        public <T> T executeReadOnly(Supplier<T> action) {
            return action.get();
        }
    }

    private static final class InMemoryUserSubscriptionRepository implements UserSubscriptionRepository {
        private final Map<Long, List<V1Subscription>> byOwner = new HashMap<>();

        void add(Long ownerId, V1Subscription subscription) {
            byOwner.computeIfAbsent(ownerId, ignored -> new ArrayList<>()).add(subscription);
        }

        @Override
        public List<V1Subscription> findActiveByOwnerId(Long ownerId) {
            return byOwner.getOrDefault(ownerId, List.of()).stream()
                    .filter(sub -> !sub.deleted())
                    .toList();
        }

        @Override
        public Optional<V1Subscription> findByOwnerIdAndId(Long ownerId, UUID id) {
            return byOwner.getOrDefault(ownerId, List.of()).stream()
                    .filter(sub -> sub.id().equals(id))
                    .findFirst();
        }

        @Override
        public V1Subscription save(Long ownerId, V1Subscription subscription) {
            List<V1Subscription> list = byOwner.computeIfAbsent(ownerId, ignored -> new ArrayList<>());
            list.removeIf(sub -> sub.id().equals(subscription.id()));
            list.add(subscription);
            return subscription;
        }
    }
}
