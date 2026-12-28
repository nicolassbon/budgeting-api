package dio.budgeting.infraestructure.http.v1;

import dio.budgeting.application.v1.V1SyncChangeCommand;
import dio.budgeting.domain.sync.SyncRecordKind;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public final class V1SyncRequestParser {

    public static final int MAX_CHANGES = 500;

    private V1SyncRequestParser() {
    }

    public static ParsedSyncRequest parse(JsonNode body) {
        if (body == null || !body.isObject()) {
            throw new V1ValidationException("Invalid request body: expected JSON object");
        }

        long cursor = V1RecordValidator.requireMillis(body, "cursor", "cursor");

        JsonNode changesNode = body.get("changes");
        if (changesNode == null || changesNode.isNull()) {
            throw new V1ValidationException("Missing required field: changes");
        }
        if (!changesNode.isArray() || changesNode.size() > MAX_CHANGES) {
            throw new V1ValidationException("Invalid field: changes");
        }

        int size = changesNode.size();
        List<V1SyncChangeCommand> commands = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            String prefix = "changes[" + i + "]";
            JsonNode changeNode = changesNode.get(i);
            if (changeNode == null || !changeNode.isObject()) {
                throw new V1ValidationException("Invalid field: " + prefix);
            }

            String changeIdPath = prefix + ".changeId";
            UUID changeId = V1RecordValidator.parseStrictUuid(
                    V1RecordValidator.requireString(changeNode, "changeId", changeIdPath),
                    changeIdPath
            );

            commands.add(parseChangePayload(changeId, changeNode));
        }

        return new ParsedSyncRequest(cursor, commands);
    }

    private static V1SyncChangeCommand parseChangePayload(UUID changeId, JsonNode changeNode) {
        JsonNode kindNode = changeNode.get("kind");
        if (kindNode == null || kindNode.isNull()) {
            return new V1SyncChangeCommand.InvalidChange(changeId, null, "Missing required field: kind");
        }
        if (!kindNode.isString()) {
            return new V1SyncChangeCommand.InvalidChange(changeId, null, "Invalid field: kind");
        }

        SyncRecordKind kind = switch (kindNode.asString()) {
            case "category" -> SyncRecordKind.CATEGORY;
            case "expense" -> SyncRecordKind.EXPENSE;
            case "subscription" -> SyncRecordKind.SUBSCRIPTION;
            default -> null;
        };
        if (kind == null) {
            return new V1SyncChangeCommand.InvalidChange(changeId, null, "Invalid field: kind");
        }

        JsonNode recordNode = changeNode.get("record");
        if (recordNode == null || recordNode.isNull()) {
            return new V1SyncChangeCommand.InvalidChange(changeId, kind, "Missing required field: record");
        }
        if (!recordNode.isObject()) {
            return new V1SyncChangeCommand.InvalidChange(changeId, kind, "Invalid field: record");
        }

        try {
            return switch (kind) {
                case CATEGORY -> new V1SyncChangeCommand.CategoryChange(
                        changeId,
                        V1RecordValidator.parseCategory(recordNode)
                );
                case EXPENSE -> new V1SyncChangeCommand.ExpenseChange(
                        changeId,
                        V1RecordValidator.parseExpense(recordNode)
                );
                case SUBSCRIPTION -> new V1SyncChangeCommand.SubscriptionChange(
                        changeId,
                        V1RecordValidator.parseSubscription(recordNode)
                );
            };
        } catch (V1ValidationException ex) {
            return new V1SyncChangeCommand.InvalidChange(changeId, kind, ex.getMessage());
        }
    }

    public record ParsedSyncRequest(long cursor, List<V1SyncChangeCommand> changes) {
    }
}
