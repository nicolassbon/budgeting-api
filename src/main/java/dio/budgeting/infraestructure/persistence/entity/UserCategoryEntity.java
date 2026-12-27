package dio.budgeting.infraestructure.persistence.entity;

import dio.budgeting.domain.category.UserCategory;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "user_category")
@IdClass(UserCategoryId.class)
@Data
@AllArgsConstructor
@NoArgsConstructor
public class UserCategoryEntity {

    @Id
    @Column(name = "owner_id", nullable = false)
    private Long ownerId;

    @Id
    @Column(nullable = false, length = 64)
    private String id;

    @Column(nullable = false, length = 40)
    private String name;

    @Column(nullable = false)
    private boolean deleted;

    @Column(name = "updated_at", nullable = false)
    private long updatedAt;

    public static UserCategoryEntity from(UserCategory category) {
        return new UserCategoryEntity(
                category.ownerId(),
                category.id(),
                category.name(),
                category.deleted(),
                category.updatedAt()
        );
    }

    public UserCategory toDomain() {
        return new UserCategory(ownerId, id, name, deleted, updatedAt);
    }
}
