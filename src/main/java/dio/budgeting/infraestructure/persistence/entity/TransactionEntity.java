package dio.budgeting.infraestructure.persistence.entity;

import dio.budgeting.domain.Category;
import dio.budgeting.domain.Currency;
import dio.budgeting.domain.Transaction;
import dio.budgeting.domain.TransactionHistoryEntry;
import dio.budgeting.domain.TransactionId;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Data
@AllArgsConstructor
@NoArgsConstructor
public class TransactionEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String description;

    @Column(name = "amount", nullable = false)
    private long amountCents;

    @Enumerated(EnumType.STRING)
    private Category category;

    @Column(name = "owner_id")
    private Long ownerId;

    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;

    @Column(name = "external_id", nullable = false)
    private UUID externalId;

    @Enumerated(EnumType.STRING)
    @Column(name = "currency", nullable = false, length = 3)
    private Currency currency;

    @Column(name = "category_id", nullable = false, length = 64)
    private String categoryId;

    @Column(name = "day", nullable = false)
    private LocalDate day;

    @Column(name = "deleted", nullable = false)
    private boolean deleted;

    @Column(name = "updated_at", nullable = false)
    private long updatedAt;

    @Column(name = "client_updated_at")
    private Long clientUpdatedAt;

    public static TransactionEntity from(Transaction transaction) {
        return new TransactionEntity(
                transaction.getId().id(),
                transaction.getDescription(),
                transaction.getAmountCents(),
                transaction.getCategory(),
                transaction.getOwnerId(),
                transaction.getOccurredAt(),
                transaction.getExternalId(),
                transaction.getCurrency(),
                transaction.getCategoryId(),
                transaction.getDay(),
                transaction.isDeleted(),
                transaction.getUpdatedAt(),
                transaction.getClientUpdatedAt()
        );
    }

    public Transaction toDomain() {
        return new Transaction(
                new TransactionId(this.id),
                this.description,
                this.amountCents,
                this.category,
                this.ownerId,
                this.occurredAt,
                this.externalId,
                this.currency,
                this.categoryId,
                this.day,
                this.deleted,
                this.updatedAt,
                this.clientUpdatedAt
        );
    }

    public TransactionHistoryEntry toHistoryEntry() {
        return new TransactionHistoryEntry(
                new TransactionId(this.id),
                this.description,
                this.amountCents,
                this.category,
                this.occurredAt
        );
    }
}
