package dio.budgeting.infraestructure.persistence.entity;

import dio.budgeting.domain.sync.SyncChange;
import dio.budgeting.domain.sync.SyncChangeStatus;
import dio.budgeting.domain.sync.SyncRecordKind;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.UUID;

@Entity
@Table(name = "sync_change")
@IdClass(SyncChangeId.class)
@Data
@AllArgsConstructor
@NoArgsConstructor
public class SyncChangeEntity {

    @Id
    @Column(name = "owner_id", nullable = false)
    private Long ownerId;

    @Id
    @Column(name = "change_id", nullable = false)
    private UUID changeId;

    @Column(name = "kind", length = 16)
    private String kind;

    @Column(name = "record_id", length = 64)
    private String recordId;

    @Column(name = "status", nullable = false, length = 16)
    private String status;

    @Column(name = "reason", length = 255)
    private String reason;

    public static SyncChangeEntity from(SyncChange change) {
        return new SyncChangeEntity(
                change.ownerId(),
                change.changeId(),
                change.kind() == null ? null : change.kind().wireValue(),
                change.recordId(),
                change.status().wireValue(),
                change.reason()
        );
    }

    public SyncChange toDomain() {
        return new SyncChange(
                ownerId,
                changeId,
                SyncRecordKind.fromWireValue(kind),
                recordId,
                SyncChangeStatus.fromWireValue(status),
                reason
        );
    }
}
