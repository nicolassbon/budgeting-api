package dio.budgeting.application.v1;

import dio.budgeting.application.port.in.V1ExpenseUseCase;
import dio.budgeting.application.port.out.TransactionRunner;
import dio.budgeting.domain.Transaction;
import dio.budgeting.domain.TransactionId;
import dio.budgeting.domain.TransactionRepository;
import dio.budgeting.domain.category.CategoryMapping;
import dio.budgeting.domain.expense.ExpenseChangeLogEntry;
import dio.budgeting.domain.expense.ExpenseChangeLogRepository;
import dio.budgeting.domain.expense.V1Expense;
import dio.budgeting.domain.sync.RecordConflictResolver;
import dio.budgeting.domain.user.UserRepository;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public class V1ExpenseService implements V1ExpenseUseCase {

    public static final long MIN_AMOUNT_CENTS = 1L;
    public static final long MAX_AMOUNT_CENTS = 99_999_999_900L;
    private static final int MAX_DESCRIPTION_CODE_POINTS = 200;
    private static final String FALLBACK_DESCRIPTION = "Sin descripción";
    private static final LocalTime NOON = LocalTime.of(12, 0);

    private final TransactionRepository transactionRepository;
    private final ExpenseChangeLogRepository changeLogRepository;
    private final UserRepository userRepository;
    private final TransactionRunner transactionRunner;
    private final Clock clock;

    public V1ExpenseService(TransactionRepository transactionRepository,
                            ExpenseChangeLogRepository changeLogRepository,
                            UserRepository userRepository,
                            TransactionRunner transactionRunner,
                            Clock clock) {
        this.transactionRepository = transactionRepository;
        this.changeLogRepository = changeLogRepository;
        this.userRepository = userRepository;
        this.transactionRunner = transactionRunner;
        this.clock = clock;
    }

    @Override
    public List<V1Expense> list(Long ownerId, LocalDate from, LocalDate to, Optional<String> categoryId) {
        if (from.isAfter(to)) {
            return List.of();
        }
        return transactionRunner.executeReadOnly(() ->
                transactionRepository.findV1Expenses(ownerId, from, to, categoryId)
                        .stream()
                        .filter(tx -> tx.getAmountCents() >= MIN_AMOUNT_CENTS && tx.getAmountCents() <= MAX_AMOUNT_CENTS)
                        .map(V1ExpenseService::toV1Expense)
                        .toList()
        );
    }

    @Override
    public V1Expense put(Long ownerId, V1Expense incoming) {
        return transactionRunner.execute(() -> {
            userRepository.lockById(ownerId);

            long nowMillis = clock.millis();
            long clampedUpdatedAt = Math.min(incoming.updatedAt(), nowMillis);
            V1Expense candidate = new V1Expense(
                    incoming.id(),
                    incoming.description(),
                    incoming.amountCents(),
                    incoming.currency(),
                    incoming.categoryId(),
                    incoming.day(),
                    incoming.deleted(),
                    clampedUpdatedAt
            );

            Optional<Transaction> existingOpt = transactionRepository.findByOwnerIdAndExternalId(ownerId, candidate.id());
            if (existingOpt.isEmpty()) {
                transactionRepository.save(toNewTransaction(ownerId, candidate, incoming.updatedAt()));
                return candidate;
            }

            Transaction stored = existingOpt.get();
            if (isIdentical(stored, candidate, incoming.updatedAt())) {
                return toV1Expense(stored);
            }

            boolean incomingWins = wins(stored, candidate);
            if (incomingWins) {
                changeLogRepository.save(replacedLogEntry(ownerId, stored, clock.instant()));
                transactionRepository.save(toUpdatedTransaction(ownerId, stored, candidate, incoming.updatedAt()));
                return candidate;
            }

            changeLogRepository.save(discardedLogEntry(ownerId, candidate, clock.instant()));
            return toV1Expense(stored);
        });
    }

    private boolean wins(Transaction stored, V1Expense incoming) {
        return RecordConflictResolver.incomingWins(
                stored.isDeleted(),
                stored.getUpdatedAt(),
                incoming.deleted(),
                incoming.updatedAt()
        );
    }

    static Transaction toNewTransaction(Long ownerId, V1Expense candidate, long clientUpdatedAt) {
        return new Transaction(
                new TransactionId(),
                candidate.description(),
                candidate.amountCents(),
                CategoryMapping.toWebCategory(candidate.categoryId()),
                ownerId,
                noonBuenosAires(candidate.day()),
                candidate.id(),
                candidate.currency(),
                candidate.categoryId(),
                candidate.day(),
                candidate.deleted(),
                candidate.updatedAt(),
                clientUpdatedAt
        );
    }

    static Transaction toUpdatedTransaction(Long ownerId, Transaction stored, V1Expense candidate, long clientUpdatedAt) {
        Instant occurredAt = candidate.day().equals(stored.getDay())
                ? stored.getOccurredAt()
                : noonBuenosAires(candidate.day());
        return new Transaction(
                stored.getId(),
                candidate.description(),
                candidate.amountCents(),
                CategoryMapping.toWebCategory(candidate.categoryId()),
                ownerId,
                occurredAt,
                stored.getExternalId(),
                candidate.currency(),
                candidate.categoryId(),
                candidate.day(),
                candidate.deleted(),
                candidate.updatedAt(),
                clientUpdatedAt
        );
    }

    static ExpenseChangeLogEntry replacedLogEntry(Long ownerId, Transaction stored, Instant loggedAt) {
        return new ExpenseChangeLogEntry(
                null,
                ownerId,
                stored.getExternalId(),
                "replaced",
                stored.getDescription(),
                stored.getAmountCents(),
                stored.getCurrency(),
                stored.getCategoryId(),
                stored.getDay(),
                stored.isDeleted(),
                stored.getUpdatedAt(),
                loggedAt
        );
    }

    static ExpenseChangeLogEntry discardedLogEntry(Long ownerId, V1Expense expense, Instant loggedAt) {
        return new ExpenseChangeLogEntry(
                null,
                ownerId,
                expense.id(),
                "discarded",
                expense.description(),
                expense.amountCents(),
                expense.currency(),
                expense.categoryId(),
                expense.day(),
                expense.deleted(),
                expense.updatedAt(),
                loggedAt
        );
    }

    private static boolean isIdentical(Transaction stored, V1Expense candidate, long rawUpdatedAt) {
        boolean sameUpdatedAt = stored.getUpdatedAt() == candidate.updatedAt()
                || Objects.equals(stored.getClientUpdatedAt(), rawUpdatedAt);
        return sameUpdatedAt
                && Objects.equals(sanitizeDescription(stored.getDescription()), candidate.description())
                && stored.getAmountCents() == candidate.amountCents()
                && stored.getCurrency() == candidate.currency()
                && Objects.equals(stored.getCategoryId(), candidate.categoryId())
                && Objects.equals(stored.getDay(), candidate.day())
                && stored.isDeleted() == candidate.deleted();
    }

    private static Instant noonBuenosAires(LocalDate day) {
        return day.atTime(NOON).atZone(Transaction.BUENOS_AIRES).toInstant();
    }

    private static V1Expense toV1Expense(Transaction tx) {
        return new V1Expense(
                tx.getExternalId(),
                sanitizeDescription(tx.getDescription()),
                tx.getAmountCents(),
                tx.getCurrency(),
                tx.getCategoryId(),
                tx.getDay(),
                tx.isDeleted(),
                tx.getUpdatedAt()
        );
    }

    private static String sanitizeDescription(String raw) {
        if (raw == null || raw.isEmpty()) {
            return FALLBACK_DESCRIPTION;
        }
        if (raw.codePointCount(0, raw.length()) <= MAX_DESCRIPTION_CODE_POINTS) {
            return raw;
        }
        int endIndex = raw.offsetByCodePoints(0, MAX_DESCRIPTION_CODE_POINTS);
        return raw.substring(0, endIndex);
    }
}
