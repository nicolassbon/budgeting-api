package dio.budgeting.infraestructure.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "user_subscription")
@IdClass(UserSubscriptionId.class)
@Data
@AllArgsConstructor
@NoArgsConstructor
public class UserSubscriptionEntity {

    @Id
    @Column(name = "owner_id", nullable = false)
    private Long ownerId;

    @Id
    @Column(nullable = false)
    private UUID id;

    @Column(nullable = false, length = 40)
    private String name;

    @Column(nullable = false, length = 20)
    private String service;

    @Column(nullable = false, length = 40)
    private String account;

    @Column(nullable = false, length = 200)
    private String note;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private String plans;

    @Column(nullable = false)
    private LocalDate created;

    @Column(nullable = false)
    private boolean ended;

    @Column(nullable = false)
    private boolean deleted;

    @Column(name = "updated_at", nullable = false)
    private long updatedAt;
}
