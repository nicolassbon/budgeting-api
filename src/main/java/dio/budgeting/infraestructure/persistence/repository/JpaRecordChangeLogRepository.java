package dio.budgeting.infraestructure.persistence.repository;

import dio.budgeting.domain.category.V1Category;
import dio.budgeting.domain.subscription.V1Subscription;
import dio.budgeting.domain.sync.RecordChangeLogRepository;
import dio.budgeting.infraestructure.persistence.entity.RecordChangeLogEntity;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.Instant;

@Repository
public class JpaRecordChangeLogRepository implements RecordChangeLogRepository {

    private final RecordChangeLogEntityRepository repository;
    private final JsonMapper jsonMapper;

    public JpaRecordChangeLogRepository(RecordChangeLogEntityRepository repository,
                                        JsonMapper jsonMapper) {
        this.repository = repository;
        this.jsonMapper = jsonMapper;
    }

    @Override
    public void saveCategoryChange(Long ownerId, String outcome, V1Category record, Instant loggedAt) {
        repository.save(new RecordChangeLogEntity(
                null,
                ownerId,
                "category",
                record.id(),
                outcome,
                toCategoryRecordJson(jsonMapper, record),
                loggedAt
        ));
    }

    @Override
    public void saveSubscriptionChange(Long ownerId, String outcome, V1Subscription record, Instant loggedAt) {
        repository.save(new RecordChangeLogEntity(
                null,
                ownerId,
                "subscription",
                record.id().toString(),
                outcome,
                toSubscriptionRecordJson(jsonMapper, record),
                loggedAt
        ));
    }

    static String toCategoryRecordJson(JsonMapper jsonMapper, V1Category record) {
        ObjectNode node = jsonMapper.createObjectNode();
        node.put("id", record.id());
        node.put("name", record.name());
        node.put("deleted", record.deleted());
        node.put("updatedAt", record.updatedAt());
        return jsonMapper.writeValueAsString(node);
    }

    static String toSubscriptionRecordJson(JsonMapper jsonMapper, V1Subscription record) {
        ObjectNode node = jsonMapper.createObjectNode();
        node.put("id", record.id().toString());
        node.put("name", record.name());
        node.put("service", record.service());
        node.put("account", record.account());
        node.put("note", record.note());
        node.set("plans", JpaUserSubscriptionRepository.toPlansJsonNode(jsonMapper, record.plans()));
        node.put("created", record.created().toString());
        node.put("ended", record.ended());
        node.put("deleted", record.deleted());
        node.put("updatedAt", record.updatedAt());
        return jsonMapper.writeValueAsString(node);
    }
}
