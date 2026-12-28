package dio.budgeting.infraestructure.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

@Entity
@Table(name = "record_change_log")
@Data
@AllArgsConstructor
@NoArgsConstructor
public class RecordChangeLogEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "owner_id", nullable = false)
    private Long ownerId;

    @Column(name = "kind", nullable = false, length = 16)
    private String kind;

    @Column(name = "record_id", nullable = false, length = 64)
    private String recordId;

    @Column(name = "outcome", nullable = false, length = 16)
    private String outcome;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "record", nullable = false, columnDefinition = "jsonb")
    private String record;

    @Column(name = "logged_at", nullable = false)
    private Instant loggedAt;
}
