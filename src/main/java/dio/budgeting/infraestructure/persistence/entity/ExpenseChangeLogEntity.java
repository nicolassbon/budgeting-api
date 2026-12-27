package dio.budgeting.infraestructure.persistence.entity;

import dio.budgeting.domain.Currency;
import dio.budgeting.domain.expense.ExpenseChangeLogEntry;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "expense_change_log")
@Data
@AllArgsConstructor
@NoArgsConstructor
public class ExpenseChangeLogEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "owner_id", nullable = false)
    private Long ownerId;

    @Column(name = "expense_id", nullable = false)
    private UUID expenseId;

    @Column(name = "outcome", nullable = false, length = 16)
    private String outcome;

    @Column(name = "description")
    private String description;

    @Column(name = "amount", nullable = false)
    private long amountCents;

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

    @Column(name = "logged_at", nullable = false)
    private Instant loggedAt;

    public static ExpenseChangeLogEntity from(ExpenseChangeLogEntry entry) {
        return new ExpenseChangeLogEntity(
                entry.id(),
                entry.ownerId(),
                entry.expenseId(),
                entry.outcome(),
                entry.description(),
                entry.amountCents(),
                entry.currency(),
                entry.categoryId(),
                entry.day(),
                entry.deleted(),
                entry.updatedAt(),
                entry.loggedAt()
        );
    }
}
