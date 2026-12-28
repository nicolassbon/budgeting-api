package dio.budgeting.application;

import dio.budgeting.application.input.PersistTransactionInput;
import dio.budgeting.application.input.TransactionHistoryFilters;
import dio.budgeting.application.output.TransactionHistoryResponse;
import dio.budgeting.application.output.TransactionOutput;
import dio.budgeting.application.port.in.TransactionUseCase;
import dio.budgeting.application.port.out.AuthenticatedUserProvider;
import dio.budgeting.application.port.out.TransactionRunner;
import dio.budgeting.application.v1.V1ExpenseService;
import dio.budgeting.domain.Category;
import dio.budgeting.domain.Currency;
import dio.budgeting.domain.Transaction;
import dio.budgeting.domain.TransactionHistoryCriteria;
import dio.budgeting.domain.TransactionHistoryEntry;
import dio.budgeting.domain.TransactionId;
import dio.budgeting.domain.TransactionRepository;
import dio.budgeting.domain.category.CategoryMapping;
import dio.budgeting.domain.user.UserRepository;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

public class TransactionService implements TransactionUseCase {

    private static final TransactionRunner INLINE_RUNNER = new TransactionRunner() {
        @Override
        public <T> T execute(Supplier<T> action) {
            return action.get();
        }

        @Override
        public <T> T executeReadOnly(Supplier<T> action) {
            return action.get();
        }
    };

    private final TransactionRepository transactionRepository;
    private final AuthenticatedUserProvider authenticatedUserProvider;
    private final UserRepository userRepository;
    private final TransactionRunner transactionRunner;
    private final Clock clock;

    public TransactionService(TransactionRepository transactionRepository,
                              AuthenticatedUserProvider authenticatedUserProvider) {
        this(transactionRepository, authenticatedUserProvider, null, INLINE_RUNNER, Clock.systemUTC());
    }

    public TransactionService(TransactionRepository transactionRepository,
                              AuthenticatedUserProvider authenticatedUserProvider,
                              UserRepository userRepository,
                              TransactionRunner transactionRunner,
                              Clock clock) {
        this.transactionRepository = transactionRepository;
        this.authenticatedUserProvider = authenticatedUserProvider;
        this.userRepository = userRepository;
        this.transactionRunner = transactionRunner;
        this.clock = clock;
    }

    @Override
    public TransactionOutput create(PersistTransactionInput input) {
        Long ownerId = authenticatedUserProvider.requireCurrentUserId();
        requireValidAmount(input.amount());
        return transactionRunner.execute(() -> {
            if (userRepository != null) {
                userRepository.lockById(ownerId);
            }
            Instant occurredAt = input.occurredAt() != null ? input.occurredAt() : clock.instant();
            LocalDate day = occurredAt.atZone(Transaction.BUENOS_AIRES).toLocalDate();
            String categoryId = CategoryMapping.toCategoryId(input.category());
            long updatedAt = Math.max(0L, clock.millis());

            var transaction = transactionRepository.save(
                    new Transaction(
                            new TransactionId(),
                            input.description(),
                            input.amount(),
                            input.category(),
                            ownerId,
                            occurredAt,
                            UUID.randomUUID(),
                            Currency.ARS,
                            categoryId,
                            day,
                            false,
                            updatedAt,
                            null
                    )
            );
            return TransactionOutput.from(transaction);
        });
    }

    @Override
    public TransactionOutput update(Long transactionId, PersistTransactionInput input) {
        Long ownerId = authenticatedUserProvider.requireCurrentUserId();
        requireValidAmount(input.amount());
        TransactionId id = new TransactionId(transactionId);
        return transactionRunner.execute(() -> {
            if (userRepository != null) {
                userRepository.lockById(ownerId);
            }
            Transaction current = transactionRepository.findByIdAndOwnerId(id, ownerId)
                    .orElseThrow(() -> new TransactionNotFoundException(transactionId));

            Instant occurredAt = input.occurredAt() != null ? input.occurredAt() : current.getOccurredAt();
            boolean sameOccurredAt = input.occurredAt() == null || input.occurredAt().equals(current.getOccurredAt());
            LocalDate day = sameOccurredAt
                    ? current.getDay()
                    : occurredAt.atZone(Transaction.BUENOS_AIRES).toLocalDate();

            String categoryId = Objects.equals(input.category(), current.getCategory())
                    ? current.getCategoryId()
                    : CategoryMapping.toCategoryId(input.category());

            long updatedAt = Math.max(clock.millis(), current.getUpdatedAt() + 1);

            var updated = transactionRepository.save(
                    new Transaction(
                            id,
                            input.description(),
                            input.amount(),
                            input.category(),
                            ownerId,
                            occurredAt,
                            current.getExternalId(),
                            current.getCurrency(),
                            categoryId,
                            day,
                            current.isDeleted(),
                            updatedAt,
                            null
                    )
            );

            return TransactionOutput.from(updated);
        });
    }

    // The phone only receives expenses that fit the /v1 contract, so none can be stored outside it.
    private static void requireValidAmount(long amountCents) {
        if (amountCents < V1ExpenseService.MIN_AMOUNT_CENTS || amountCents > V1ExpenseService.MAX_AMOUNT_CENTS) {
            throw new InvalidTransactionAmountException();
        }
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
