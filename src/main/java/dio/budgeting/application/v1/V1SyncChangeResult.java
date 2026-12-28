package dio.budgeting.application.v1;

import dio.budgeting.domain.sync.SyncChangeStatus;

import java.util.UUID;

public record V1SyncChangeResult(
        UUID changeId,
        SyncChangeStatus status,
        String reason
) {
}
