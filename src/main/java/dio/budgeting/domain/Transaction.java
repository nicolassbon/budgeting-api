package dio.budgeting.domain;

import dio.budgeting.domain.category.CategoryMapping;
import lombok.Getter;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

@Getter
public class Transaction {

    public static final ZoneId BUENOS_AIRES = ZoneId.of("America/Argentina/Buenos_Aires");

    private final TransactionId id;
    private final String description;
    private final long amountCents;
    private final Category category;
    private final Long ownerId;
    private final Instant occurredAt;
    private final UUID externalId;
    private final Currency currency;
    private final String categoryId;
    private final LocalDate day;
    private final boolean deleted;
    private final long updatedAt;
    private final Long clientUpdatedAt;

    public Transaction(TransactionId id, String description, long amountCents, Category category) {
        this(id, description, amountCents, category, null, null);
    }

    public Transaction(TransactionId id, String description, long amountCents, Category category, Long ownerId) {
        this(id, description, amountCents, category, ownerId, null);
    }

    public Transaction(TransactionId id,
                       String description,
                       long amountCents,
                       Category category,
                       Long ownerId,
                       Instant occurredAt) {
        this(
                id,
                description,
                amountCents,
                category,
                ownerId,
                occurredAt,
                UUID.randomUUID(),
                Currency.ARS,
                CategoryMapping.toCategoryId(category),
                occurredAt != null ? occurredAt.atZone(BUENOS_AIRES).toLocalDate() : LocalDate.now(BUENOS_AIRES),
                false,
                occurredAt != null ? Math.max(0L, occurredAt.toEpochMilli()) : 0L
        );
    }

    public Transaction(TransactionId id,
                       String description,
                       long amountCents,
                       Category category,
                       Long ownerId,
                       Instant occurredAt,
                       UUID externalId,
                       Currency currency,
                       String categoryId,
                       LocalDate day,
                       boolean deleted,
                       long updatedAt) {
        this(id, description, amountCents, category, ownerId, occurredAt, externalId, currency, categoryId, day, deleted, updatedAt, null);
    }

    public Transaction(TransactionId id,
                       String description,
                       long amountCents,
                       Category category,
                       Long ownerId,
                       Instant occurredAt,
                       UUID externalId,
                       Currency currency,
                       String categoryId,
                       LocalDate day,
                       boolean deleted,
                       long updatedAt,
                       Long clientUpdatedAt) {
        this.id = id;
        this.description = description;
        this.amountCents = amountCents;
        this.category = category;
        this.ownerId = ownerId;
        this.occurredAt = occurredAt;
        this.externalId = externalId;
        this.currency = currency;
        this.categoryId = categoryId;
        this.day = day;
        this.deleted = deleted;
        this.updatedAt = updatedAt;
        this.clientUpdatedAt = clientUpdatedAt;
    }

    public Transaction(String description, long amountCents, Category category) {
        this(new TransactionId(), description, amountCents, category, null, null);
    }

    public Transaction(String description, long amountCents, Category category, Long ownerId) {
        this(new TransactionId(), description, amountCents, category, ownerId, null);
    }

    public Transaction(String description, long amountCents, Category category, Long ownerId, Instant occurredAt) {
        this(new TransactionId(), description, amountCents, category, ownerId, occurredAt);
    }
}
