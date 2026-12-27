package dio.budgeting.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TransactionRepository {
    Transaction save(Transaction transaction);
    Optional<Transaction> findByIdAndOwnerId(TransactionId id, Long ownerId);
    List<Transaction> findAllByCategoryAndOwnerId(Category category, Long ownerId);
    List<TransactionHistoryEntry> findHistory(TransactionHistoryCriteria criteria);
    DashboardAggregate aggregateByOwnerAndPeriod(Long ownerId, Instant from, Instant to);

    default Optional<Transaction> findByOwnerIdAndExternalId(Long ownerId, UUID externalId) {
        return Optional.empty();
    }

    default List<Transaction> findV1Expenses(Long ownerId, LocalDate from, LocalDate to, Optional<String> categoryId) {
        return List.of();
    }
}
