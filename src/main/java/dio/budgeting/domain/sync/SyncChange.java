package dio.budgeting.domain.sync;

import java.util.UUID;

public record SyncChange(
        Long ownerId,
        UUID changeId,
        SyncRecordKind kind,
        String recordId,
        SyncChangeStatus status,
        String reason
) {
}
