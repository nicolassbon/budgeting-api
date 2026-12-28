package dio.budgeting.infraestructure.persistence.repository;

import dio.budgeting.domain.Currency;
import dio.budgeting.domain.subscription.PlanInterval;
import dio.budgeting.domain.subscription.SubscriptionPlan;
import dio.budgeting.domain.subscription.UserSubscriptionRepository;
import dio.budgeting.domain.subscription.V1Subscription;
import dio.budgeting.infraestructure.persistence.entity.UserSubscriptionEntity;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

@Repository
public class JpaUserSubscriptionRepository implements UserSubscriptionRepository {

    private final UserSubscriptionEntityRepository repository;
    private final JsonMapper jsonMapper;

    public JpaUserSubscriptionRepository(UserSubscriptionEntityRepository repository,
                                         JsonMapper jsonMapper) {
        this.repository = repository;
        this.jsonMapper = jsonMapper;
    }

    @Override
    public List<V1Subscription> findActiveByOwnerId(Long ownerId) {
        return repository.findByOwnerIdAndDeletedFalse(ownerId).stream()
                .map(this::toDomain)
                .toList();
    }

    private V1Subscription toDomain(UserSubscriptionEntity entity) {
        return new V1Subscription(
                entity.getId(),
                entity.getName(),
                entity.getService(),
                entity.getAccount(),
                entity.getNote(),
                parsePlans(entity.getPlans()),
                entity.getCreated(),
                entity.isEnded(),
                entity.isDeleted(),
                entity.getUpdatedAt()
        );
    }

    private List<SubscriptionPlan> parsePlans(String plansJson) {
        JsonNode root = jsonMapper.readTree(plansJson);
        List<SubscriptionPlan> plans = new ArrayList<>(root.size());
        for (JsonNode node : root) {
            JsonNode freeEveryNode = node.get("freeEvery");
            JsonNode instalmentsNode = node.get("instalments");
            plans.add(new SubscriptionPlan(
                    LocalDate.parse(node.get("from").asString()),
                    node.get("paused").booleanValue(),
                    node.get("amountCents").longValue(),
                    Currency.valueOf(node.get("currency").asString()),
                    PlanInterval.fromWireValue(node.get("every").asString()),
                    LocalDate.parse(node.get("start").asString()),
                    freeEveryNode == null || freeEveryNode.isNull() ? null : freeEveryNode.intValue(),
                    instalmentsNode == null || instalmentsNode.isNull() ? null : instalmentsNode.intValue()
            ));
        }
        return plans;
    }
}
