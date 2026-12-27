package dio.budgeting.application;

import dio.budgeting.application.input.PersistTransactionInput;
import dio.budgeting.application.input.TransactionHistoryFilters;
import dio.budgeting.application.output.TransactionHistoryResponse;
import dio.budgeting.application.output.TransactionOutput;
import dio.budgeting.application.port.in.TransactionUseCase;
import dio.budgeting.application.port.out.AuthenticatedUserProvider;
import dio.budgeting.domain.Category;
import dio.budgeting.domain.Transaction;
import dio.budgeting.domain.TransactionHistoryEntry;
import dio.budgeting.domain.TransactionHistoryCriteria;
import dio.budgeting.domain.TransactionId;
import dio.budgeting.domain.TransactionRepository;

import java.time.Instant;
import java.util.List;

public class TransactionService implements TransactionUseCase {

    private final TransactionRepository transactionRepository;
    private final AuthenticatedUserProvider authenticatedUserProvider;

    public TransactionService(TransactionRepository transactionRepository,
                              AuthenticatedUserProvider authenticatedUserProvider) {
        this.transactionRepository = transactionRepository;
        this.authenticatedUserProvider = authenticatedUserProvider;
    }

    @Override
    public TransactionOutput create(PersistTransactionInput input) {
        Long ownerId = authenticatedUserProvider.requireCurrentUserId();
        Instant occurredAt = input.occurredAt() != null ? input.occurredAt() : Instant.now();
        var transaction = transactionRepository.save(
                new Transaction(input.description(), input.amount(), input.category(), ownerId, occurredAt)
        );
        return TransactionOutput.from(transaction);
    }

    @Override
    public TransactionOutput update(Long transactionId, PersistTransactionInput input) {
        Long ownerId = authenticatedUserProvider.requireCurrentUserId();
        TransactionId id = new TransactionId(transactionId);
        Transaction current = transactionRepository.findByIdAndOwnerId(id, ownerId)
                .orElseThrow(() -> new TransactionNotFoundException(transactionId));
        Instant occurredAt = input.occurredAt() != null ? input.occurredAt() : current.getOccurredAt();

        var updated = transactionRepository.save(
                new Transaction(
                        id,
                        input.description(),
                        input.amount(),
                        input.category(),
                        ownerId,
                        occurredAt
                )
        );

        return TransactionOutput.from(updated);
    }

    @Override
    public List<TransactionOutput> findAllByCategory(Category category) {
        Long ownerId = authenticatedUserProvider.requireCurrentUserId();
        return transactionRepository.findAllByCategoryAndOwnerId(category, ownerId)
                .stream()
                .map(TransactionOutput::from)
                .toList();
    }

    @Override
    public TransactionHistoryResponse findHistory(TransactionHistoryFilters filters) {
        Long ownerId = authenticatedUserProvider.requireCurrentUserId();
        var scopedCriteria = new TransactionHistoryCriteria(
                ownerId,
                filters.from(),
                filters.to(),
                filters.category()
        );
        var entries = transactionRepository.findHistory(scopedCriteria);
        List<TransactionOutput> items = entries.stream()
                .map(TransactionService::toOutput)
                .toList();

        long totalAmountCents = entries.stream()
                .mapToLong(TransactionHistoryEntry::amountCents)
                .sum();
        double totalAmount = totalAmountCents / 100.0;
        long transactionCount = items.size();

        return new TransactionHistoryResponse(items, totalAmountCents, totalAmount, transactionCount);
    }

    private static TransactionOutput toOutput(TransactionHistoryEntry entry) {
        return new TransactionOutput(
                entry.id().id().toString(),
                entry.description(),
                entry.category().name(),
                (double) entry.amountCents(),
                entry.occurredAt()
        );
    }
}

