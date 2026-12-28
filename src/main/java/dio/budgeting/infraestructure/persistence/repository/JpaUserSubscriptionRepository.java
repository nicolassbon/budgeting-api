package dio.budgeting.infraestructure.persistence.repository;

import dio.budgeting.domain.Currency;
import dio.budgeting.domain.subscription.PlanInterval;
import dio.budgeting.domain.subscription.SubscriptionPlan;
import dio.budgeting.domain.subscription.UserSubscriptionRepository;
import dio.budgeting.domain.subscription.V1Subscription;
import dio.budgeting.infraestructure.persistence.entity.UserSubscriptionEntity;
import dio.budgeting.infraestructure.persistence.entity.UserSubscriptionId;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class JpaUserSubscriptionRepository implements UserSubscriptionRepository {

    private final UserSubscriptionEntityRepository repository;
    private final EntityManager entityManager;
    private final JsonMapper jsonMapper;

    public JpaUserSubscriptionRepository(UserSubscriptionEntityRepository repository,
                                         EntityManager entityManager,
                                         JsonMapper jsonMapper) {
        this.repository = repository;
        this.entityManager = entityManager;
        this.jsonMapper = jsonMapper;
    }

    @Override
    public List<V1Subscription> findActiveByOwnerId(Long ownerId) {
        return repository.findByOwnerIdAndDeletedFalse(ownerId).stream()
                .map(this::toDomain)
                .toList();
    }

    @Override
    public Optional<V1Subscription> findByOwnerIdAndId(Long ownerId, UUID id) {
        return repository.findById(new UserSubscriptionId(ownerId, id))
                .map(this::toDomain);
    }

    @Override
    public V1Subscription save(Long ownerId, V1Subscription subscription) {
        UserSubscriptionEntity entity = toEntity(ownerId, subscription);
        return toDomain(repository.save(entity));
    }

    @Override
    public V1Subscription insert(Long ownerId, V1Subscription subscription) {
        UserSubscriptionEntity entity = toEntity(ownerId, subscription);
        entityManager.persist(entity);
        return toDomain(entity);
    }

    private UserSubscriptionEntity toEntity(Long ownerId, V1Subscription subscription) {
        String plansJson = jsonMapper.writeValueAsString(toPlansJsonNode(jsonMapper, subscription.plans()));
        return new UserSubscriptionEntity(
                ownerId,
                subscription.id(),
                subscription.name(),
                subscription.service(),
                subscription.account(),
                subscription.note(),
                plansJson,
                subscription.created(),
                subscription.ended(),
                subscription.deleted(),
                subscription.updatedAt()
        );
    }

    static ArrayNode toPlansJsonNode(JsonMapper jsonMapper, List<SubscriptionPlan> plans) {
        ArrayNode array = jsonMapper.createArrayNode();
        for (SubscriptionPlan plan : plans) {
            ObjectNode node = jsonMapper.createObjectNode();
            node.put("from", plan.from().toString());
            node.put("paused", plan.paused());
            node.put("amountCents", plan.amountCents());
            node.put("currency", plan.currency().name());
            node.put("every", plan.every().wireValue());
            node.put("start", plan.start().toString());
            if (plan.freeEvery() == null) {
                node.putNull("freeEvery");
            } else {
                node.put("freeEvery", plan.freeEvery());
            }
            if (plan.instalments() == null) {
                node.putNull("instalments");
            } else {
                node.put("instalments", plan.instalments());
            }
            array.add(node);
        }
        return array;
    }

    private V1Subscription toDomain(UserSubscriptionEntity entity) {
        return new V1Subscription(
                entity.getId(),
                entity.getName(),
                entity.getService(),
                entity.getAccount(),
                entity.getNote(),
                parsePlans(jsonMapper, entity.getPlans()),
                entity.getCreated(),
                entity.isEnded(),
                entity.isDeleted(),
                entity.getUpdatedAt()
        );
    }

    static List<SubscriptionPlan> parsePlans(JsonMapper jsonMapper, String plansJson) {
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
