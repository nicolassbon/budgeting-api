package dio.budgeting.infraestructure.persistence.repository;

import dio.budgeting.domain.Category;
import dio.budgeting.domain.DashboardAggregate;
import dio.budgeting.domain.TransactionHistoryCriteria;
import dio.budgeting.infraestructure.persistence.entity.TransactionEntity;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.CrudRepository;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TransactionEntityRepository extends CrudRepository<TransactionEntity, Long> {

    @Query("""
            SELECT t
            FROM TransactionEntity t
            WHERE t.id = :id
              AND t.ownerId = :ownerId
              AND t.deleted = false
              AND t.currency = dio.budgeting.domain.Currency.ARS
            """)
    Optional<TransactionEntity> findWebByIdAndOwnerId(@Param("id") Long id, @Param("ownerId") Long ownerId);

    @Query("""
            SELECT t
            FROM TransactionEntity t
            WHERE t.category = :category
              AND t.ownerId = :ownerId
              AND t.deleted = false
              AND t.currency = dio.budgeting.domain.Currency.ARS
            """)
    List<TransactionEntity> findWebAllByCategoryAndOwnerId(@Param("category") Category category,
                                                           @Param("ownerId") Long ownerId);

    @Query("""
            SELECT t
            FROM TransactionEntity t
            WHERE t.ownerId = :ownerId
              AND t.deleted = false
              AND t.currency = dio.budgeting.domain.Currency.ARS
            ORDER BY t.occurredAt DESC
            """)
    List<TransactionEntity> findWebAllByOwnerIdOrderByOccurredAtDesc(@Param("ownerId") Long ownerId);

    @Query("""
            SELECT t
            FROM TransactionEntity t
            WHERE t.ownerId = :ownerId
              AND t.category = :category
              AND t.deleted = false
              AND t.currency = dio.budgeting.domain.Currency.ARS
            ORDER BY t.occurredAt DESC
            """)
    List<TransactionEntity> findWebAllByOwnerIdAndCategoryOrderByOccurredAtDesc(@Param("ownerId") Long ownerId,
                                                                                @Param("category") Category category);

    @Query("""
            SELECT t
            FROM TransactionEntity t
            WHERE t.ownerId = :ownerId
              AND t.deleted = false
              AND t.currency = dio.budgeting.domain.Currency.ARS
              AND t.occurredAt >= :from
            ORDER BY t.occurredAt DESC
            """)
    List<TransactionEntity> findHistoryFrom(@Param("ownerId") Long ownerId,
                                            @Param("from") Instant from);

    @Query("""
            SELECT t
            FROM TransactionEntity t
            WHERE t.ownerId = :ownerId
              AND t.category = :category
              AND t.deleted = false
              AND t.currency = dio.budgeting.domain.Currency.ARS
              AND t.occurredAt >= :from
            ORDER BY t.occurredAt DESC
            """)
    List<TransactionEntity> findHistoryFromByCategory(@Param("ownerId") Long ownerId,
                                                      @Param("category") Category category,
                                                      @Param("from") Instant from);

    @Query("""
            SELECT t
            FROM TransactionEntity t
            WHERE t.ownerId = :ownerId
              AND t.deleted = false
              AND t.currency = dio.budgeting.domain.Currency.ARS
              AND t.occurredAt < :to
            ORDER BY t.occurredAt DESC
            """)
    List<TransactionEntity> findHistoryTo(@Param("ownerId") Long ownerId,
                                          @Param("to") Instant to);

    @Query("""
            SELECT t
            FROM TransactionEntity t
            WHERE t.ownerId = :ownerId
              AND t.category = :category
              AND t.deleted = false
              AND t.currency = dio.budgeting.domain.Currency.ARS
              AND t.occurredAt < :to
            ORDER BY t.occurredAt DESC
            """)
    List<TransactionEntity> findHistoryToByCategory(@Param("ownerId") Long ownerId,
                                                    @Param("category") Category category,
                                                    @Param("to") Instant to);

    @Query("""
            SELECT t
            FROM TransactionEntity t
            WHERE t.ownerId = :ownerId
              AND t.deleted = false
              AND t.currency = dio.budgeting.domain.Currency.ARS
              AND t.occurredAt >= :from
              AND t.occurredAt < :to
            ORDER BY t.occurredAt DESC
            """)
    List<TransactionEntity> findHistoryInRange(@Param("ownerId") Long ownerId,
                                               @Param("from") Instant from,
                                               @Param("to") Instant to);

    @Query("""
            SELECT t
            FROM TransactionEntity t
            WHERE t.ownerId = :ownerId
              AND t.category = :category
              AND t.deleted = false
              AND t.currency = dio.budgeting.domain.Currency.ARS
              AND t.occurredAt >= :from
              AND t.occurredAt < :to
            ORDER BY t.occurredAt DESC
            """)
    List<TransactionEntity> findHistoryInRangeByCategory(@Param("ownerId") Long ownerId,
                                                         @Param("category") Category category,
                                                         @Param("from") Instant from,
                                                         @Param("to") Instant to);

    @Query("""
            SELECT COALESCE(SUM(t.amountCents), 0) AS totalAmount, COUNT(t) AS transactionCount
            FROM TransactionEntity t
            WHERE t.ownerId = :ownerId
              AND t.deleted = false
              AND t.currency = dio.budgeting.domain.Currency.ARS
              AND t.occurredAt >= :from
              AND t.occurredAt < :to
            """)
    SummaryProjection summarizeByOwnerAndPeriod(@Param("ownerId") Long ownerId,
                                                @Param("from") Instant from,
                                                @Param("to") Instant to);

    @Query("""
            SELECT t.category AS category, COALESCE(SUM(t.amountCents), 0) AS totalAmount, COUNT(t) AS transactionCount
            FROM TransactionEntity t
            WHERE t.ownerId = :ownerId
              AND t.deleted = false
              AND t.currency = dio.budgeting.domain.Currency.ARS
              AND t.occurredAt >= :from
              AND t.occurredAt < :to
            GROUP BY t.category
            ORDER BY SUM(t.amountCents) DESC
            """)
    List<CategoryAggregateProjection> aggregateCategoriesByOwnerAndPeriod(@Param("ownerId") Long ownerId,
                                                                          @Param("from") Instant from,
                                                                          @Param("to") Instant to);

    Optional<TransactionEntity> findByOwnerIdAndExternalId(Long ownerId, UUID externalId);

    @Query("""
            SELECT t
            FROM TransactionEntity t
            WHERE t.ownerId = :ownerId
              AND t.deleted = false
              AND t.day >= :from
              AND t.day <= :to
            ORDER BY t.day DESC, t.updatedAt DESC, t.externalId DESC
            """)
    List<TransactionEntity> findV1Expenses(@Param("ownerId") Long ownerId,
                                           @Param("from") LocalDate from,
                                           @Param("to") LocalDate to);

    @Query("""
            SELECT t
            FROM TransactionEntity t
            WHERE t.ownerId = :ownerId
              AND t.deleted = false
              AND t.day >= :from
              AND t.day <= :to
              AND t.categoryId = :categoryId
            ORDER BY t.day DESC, t.updatedAt DESC, t.externalId DESC
            """)
    List<TransactionEntity> findV1ExpensesByCategory(@Param("ownerId") Long ownerId,
                                                     @Param("from") LocalDate from,
                                                     @Param("to") LocalDate to,
                                                     @Param("categoryId") String categoryId);

    default List<TransactionEntity> findHistory(TransactionHistoryCriteria criteria) {
        boolean hasFrom = criteria.from().isPresent();
        boolean hasTo = criteria.to().isPresent();
        boolean hasCategory = criteria.category().isPresent();

        if (hasFrom && hasTo) {
            if (hasCategory) {
                return findHistoryInRangeByCategory(
                        criteria.ownerId(),
                        criteria.category().orElseThrow(),
                        criteria.from().orElseThrow(),
                        criteria.to().orElseThrow()
                );
            }
            return findHistoryInRange(
                    criteria.ownerId(),
                    criteria.from().orElseThrow(),
                    criteria.to().orElseThrow()
            );
        }

        if (hasFrom) {
            if (hasCategory) {
                return findHistoryFromByCategory(
                        criteria.ownerId(),
                        criteria.category().orElseThrow(),
                        criteria.from().orElseThrow()
                );
            }
            return findHistoryFrom(criteria.ownerId(), criteria.from().orElseThrow());
        }

        if (hasTo) {
            if (hasCategory) {
                return findHistoryToByCategory(
                        criteria.ownerId(),
                        criteria.category().orElseThrow(),
                        criteria.to().orElseThrow()
                );
            }
            return findHistoryTo(criteria.ownerId(), criteria.to().orElseThrow());
        }

        if (hasCategory) {
            return findWebAllByOwnerIdAndCategoryOrderByOccurredAtDesc(
                    criteria.ownerId(),
                    criteria.category().orElseThrow()
            );
        }

        return findWebAllByOwnerIdOrderByOccurredAtDesc(criteria.ownerId());
    }

    default DashboardAggregate aggregateByOwnerAndPeriod(Long ownerId, Instant from, Instant to) {
        var summary = summarizeByOwnerAndPeriod(ownerId, from, to);
        var aggregates = aggregateCategoriesByOwnerAndPeriod(ownerId, from, to).stream()
                .map(row -> new DashboardAggregate.CategoryAggregate(
                        row.getCategory(),
                        row.getTotalAmount(),
                        row.getTransactionCount()
                ))
                .toList();
        return new DashboardAggregate(summary.getTotalAmount(), summary.getTransactionCount(), aggregates);
    }

    interface SummaryProjection {
        long getTotalAmount();
        long getTransactionCount();
    }

    interface CategoryAggregateProjection {
        Category getCategory();
        long getTotalAmount();
        long getTransactionCount();
    }
}
