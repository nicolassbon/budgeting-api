package dio.budgeting.application;

import dio.budgeting.application.input.PersistTransactionInput;
import dio.budgeting.application.input.TransactionHistoryFilters;
import dio.budgeting.application.port.out.TransactionRunner;
import dio.budgeting.domain.Category;
import dio.budgeting.domain.DashboardAggregate;
import dio.budgeting.domain.Transaction;
import dio.budgeting.domain.TransactionHistoryCriteria;
import dio.budgeting.domain.TransactionHistoryEntry;
import dio.budgeting.domain.TransactionId;
import dio.budgeting.domain.TransactionRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TransactionServiceTest {

    private static final TransactionRunner DIRECT_RUNNER = new TransactionRunner() {
        @Override
        public <T> T execute(Supplier<T> action) {
            return action.get();
        }

        @Override
        public <T> T executeReadOnly(Supplier<T> action) {
            return action.get();
        }
    };

    @Test
    void shouldCreateTransactionByDelegatingToRepositoryAndMappingOutput() {
        var repository = new FakeTransactionRepository();
        Instant fixedNow = Instant.parse("2026-03-15T10:00:00Z");
        var service = new TransactionService(repository, () -> 42L, null, DIRECT_RUNNER, Clock.fixed(fixedNow, ZoneOffset.UTC));

        var output = service.create(new PersistTransactionInput("Supermarket", 1250L, Category.COMIDA, null));

        assertThat(repository.savedTransaction()).isNotNull();
        assertThat(repository.savedTransaction().getDescription()).isEqualTo("Supermarket");
        assertThat(repository.savedTransaction().getAmountCents()).isEqualTo(1250L);
        assertThat(repository.savedTransaction().getCategory()).isEqualTo(Category.COMIDA);
        assertThat(repository.savedTransaction().getOwnerId()).isEqualTo(42L);
        assertThat(repository.savedTransaction().getOccurredAt()).isEqualTo(fixedNow);

        assertThat(output.id()).isEqualTo("99");
        assertThat(output.description()).isEqualTo("Supermarket");
        assertThat(output.category()).isEqualTo("COMIDA");
        assertThat(output.value()).isEqualTo(1250.0);
    }

    @Test
    void shouldCreateTransactionWithExplicitOccurredAt() {
        var repository = new FakeTransactionRepository();
        var service = new TransactionService(repository, () -> 42L);
        Instant explicit = Instant.parse("2026-03-15T10:00:00Z");

        var output = service.create(new PersistTransactionInput("Lunch", 1000L, Category.COMIDA, explicit));

        assertThat(repository.savedTransaction().getOccurredAt()).isEqualTo(explicit);
        assertThat(output.date()).isEqualTo(explicit);
    }

    @Test
    void shouldUpdateScopedTransactionAndPreserveExistingOccurredAtWhenDateIsMissing() {
        var repository = new FakeTransactionRepository();
        repository.transactionToFind = Optional.of(
                new Transaction(
                        new TransactionId(10L),
                        "Old grocery",
                        1250L,
                        Category.COMIDA,
                        42L,
                        Instant.parse("2026-03-05T10:00:00Z")
                )
        );
        var service = new TransactionService(repository, () -> 42L);

        var output = service.update(10L, new PersistTransactionInput("New grocery", 2500L, Category.FARMACIA, null));

        assertThat(repository.findById()).isEqualTo(new TransactionId(10L));
        assertThat(repository.findByOwnerId()).isEqualTo(42L);
        assertThat(repository.savedTransaction().getId().id()).isEqualTo(10L);
        assertThat(repository.savedTransaction().getDescription()).isEqualTo("New grocery");
        assertThat(repository.savedTransaction().getAmountCents()).isEqualTo(2500L);
        assertThat(repository.savedTransaction().getCategory()).isEqualTo(Category.FARMACIA);
        assertThat(repository.savedTransaction().getOccurredAt()).isEqualTo(Instant.parse("2026-03-05T10:00:00Z"));
        assertThat(output.id()).isEqualTo("10");
        assertThat(output.description()).isEqualTo("New grocery");
        assertThat(output.category()).isEqualTo("FARMACIA");
        assertThat(output.value()).isEqualTo(2500.0);
        assertThat(output.date()).isEqualTo(Instant.parse("2026-03-05T10:00:00Z"));
    }

    @Test
    void shouldRejectUpdateWhenTransactionDoesNotBelongToAuthenticatedOwner() {
        var repository = new FakeTransactionRepository();
        var service = new TransactionService(repository, () -> 42L);

        org.assertj.core.api.Assertions.assertThatThrownBy(
                () -> service.update(99L, new PersistTransactionInput("Missing", 100L, Category.COMIDA, null))
        )
                .isInstanceOf(TransactionNotFoundException.class)
                .hasMessage("Transaction not found: 99");

        assertThat(repository.findById()).isEqualTo(new TransactionId(99L));
        assertThat(repository.findByOwnerId()).isEqualTo(42L);
    }

    @ParameterizedTest
    @ValueSource(longs = {Long.MIN_VALUE, -1L, 0L, 99_999_999_901L, Long.MAX_VALUE})
    void shouldRejectAmountsOutsideTheV1ContractWithoutSaving(long amount) {
        var repository = new FakeTransactionRepository();
        repository.transactionToFind = Optional.of(new Transaction(
                new TransactionId(10L), "Lunch", 1250L, Category.COMIDA, 42L, Instant.parse("2026-03-05T10:00:00Z")));
        var service = new TransactionService(repository, () -> 42L);
        var input = new PersistTransactionInput("Lunch", amount, Category.COMIDA, null);

        assertThatThrownBy(() -> service.create(input)).isInstanceOf(InvalidTransactionAmountException.class);
        assertThatThrownBy(() -> service.update(10L, input)).isInstanceOf(InvalidTransactionAmountException.class);

        assertThat(repository.savedTransaction()).isNull();
    }

    @Test
    void shouldListTransactionsByCategoryByDelegatingToRepositoryAndMappingOutput() {
        var repository = new FakeTransactionRepository();
        repository.transactionsToReturn = List.of(
                new Transaction(new TransactionId(10L), "Pharmacy", 450L, Category.FARMACIA, 84L, Instant.parse("2026-03-01T00:00:00Z"))
        );
        var service = new TransactionService(repository, () -> 84L);

        var outputs = service.findAllByCategory(Category.FARMACIA);

        assertThat(repository.requestedCategory()).isEqualTo(Category.FARMACIA);
        assertThat(repository.requestedOwnerId()).isEqualTo(84L);
        assertThat(outputs)
                .singleElement()
                .satisfies(output -> {
                    assertThat(output.id()).isEqualTo("10");
                    assertThat(output.description()).isEqualTo("Pharmacy");
                    assertThat(output.category()).isEqualTo("FARMACIA");
                    assertThat(output.value()).isEqualTo(450.0);
                    assertThat(output.date()).isEqualTo(Instant.parse("2026-03-01T00:00:00Z"));
                });
    }

    @Test
    void shouldFindHistoryScopedToAuthenticatedOwnerWithinDateRange() {
        var repository = new FakeTransactionRepository();
        repository.historyToReturn = List.of(
                new TransactionHistoryEntry(new TransactionId(1L), "Coffee", 500L, Category.COMIDA, Instant.parse("2026-03-10T08:00:00Z"))
        );
        var service = new TransactionService(repository, () -> 7L);
        var filters = new TransactionHistoryFilters(
                Optional.of(Instant.parse("2026-03-01T00:00:00Z")),
                Optional.of(Instant.parse("2026-04-01T00:00:00Z")),
                Optional.empty()
        );

        var response = service.findHistory(filters);

        assertThat(repository.lastHistoryFilters()).isNotNull();
        assertThat(repository.lastHistoryFilters().ownerId()).isEqualTo(7L);
        assertThat(repository.lastHistoryFilters().from()).contains(Instant.parse("2026-03-01T00:00:00Z"));
        assertThat(repository.lastHistoryFilters().to()).contains(Instant.parse("2026-04-01T00:00:00Z"));
        assertThat(repository.lastHistoryFilters().category()).isEmpty();
        assertThat(response.items())
                .singleElement()
                .satisfies(output -> {
                    assertThat(output.id()).isEqualTo("1");
                    assertThat(output.description()).isEqualTo("Coffee");
                    assertThat(output.category()).isEqualTo("COMIDA");
                    assertThat(output.value()).isEqualTo(500.0);
                    assertThat(output.date()).isEqualTo(Instant.parse("2026-03-10T08:00:00Z"));
                });
        assertThat(response.totalAmountCents()).isEqualTo(500L);
        assertThat(response.totalAmount()).isEqualTo(5.0);
        assertThat(response.transactionCount()).isEqualTo(1L);
    }

    @Test
    void shouldFindHistoryWithCategoryFilter() {
        var repository = new FakeTransactionRepository();
        repository.historyToReturn = List.of();
        var service = new TransactionService(repository, () -> 7L);
        var filters = new TransactionHistoryFilters(
                Optional.of(Instant.parse("2026-03-01T00:00:00Z")),
                Optional.of(Instant.parse("2026-04-01T00:00:00Z")),
                Optional.of(Category.FARMACIA)
        );

        var response = service.findHistory(filters);

        assertThat(repository.lastHistoryFilters().category()).contains(Category.FARMACIA);
        assertThat(response.items()).isEmpty();
        assertThat(response.totalAmountCents()).isEqualTo(0L);
        assertThat(response.totalAmount()).isEqualTo(0.0);
        assertThat(response.transactionCount()).isEqualTo(0L);
    }

    @Test
    void shouldComputeHistoryTotalsFromAllRepositoryEntries() {
        var repository = new FakeTransactionRepository();
        repository.historyToReturn = List.of(
                new TransactionHistoryEntry(new TransactionId(1L), "Coffee", 500L, Category.COMIDA, Instant.parse("2026-03-10T08:00:00Z")),
                new TransactionHistoryEntry(new TransactionId(2L), "Subway", 2250L, Category.TRANSPORTE, Instant.parse("2026-03-12T08:00:00Z")),
                new TransactionHistoryEntry(new TransactionId(3L), "Groceries", 3000L, Category.COMIDA, Instant.parse("2026-03-15T08:00:00Z"))
        );
        var service = new TransactionService(repository, () -> 7L);
        var filters = new TransactionHistoryFilters(
                Optional.of(Instant.parse("2026-03-01T00:00:00Z")),
                Optional.of(Instant.parse("2026-04-01T00:00:00Z")),
                Optional.empty()
        );

        var response = service.findHistory(filters);

        assertThat(response.transactionCount()).isEqualTo(3L);
        assertThat(response.totalAmountCents()).isEqualTo(5750L);
        assertThat(response.totalAmount()).isEqualTo(57.5);
        assertThat(response.totalAmount()).isEqualTo(response.totalAmountCents() / 100.0);
        assertThat(response.items()).hasSize(3);
        assertThat(response.items().get(0).value()).isEqualTo(500.0);
        assertThat(response.items().get(1).value()).isEqualTo(2250.0);
        assertThat(response.items().get(2).value()).isEqualTo(3000.0);
    }

    @Test
    void shouldComputeTotalAmountInPesosAsTotalAmountCentsDividedBy100() {
        var repository = new FakeTransactionRepository();
        repository.historyToReturn = List.of(
                new TransactionHistoryEntry(new TransactionId(1L), "Coffee", 500L, Category.COMIDA, Instant.parse("2026-03-10T08:00:00Z")),
                new TransactionHistoryEntry(new TransactionId(2L), "Subway", 2250L, Category.TRANSPORTE, Instant.parse("2026-03-12T08:00:00Z")),
                new TransactionHistoryEntry(new TransactionId(3L), "Groceries", 3000L, Category.COMIDA, Instant.parse("2026-03-15T08:00:00Z"))
        );
        var service = new TransactionService(repository, () -> 7L);
        var filters = new TransactionHistoryFilters(
                Optional.of(Instant.parse("2026-03-01T00:00:00Z")),
                Optional.of(Instant.parse("2026-04-01T00:00:00Z")),
                Optional.empty()
        );

        var response = service.findHistory(filters);

        assertThat(response.totalAmountCents()).isEqualTo(5750L);
        assertThat(response.totalAmount()).isEqualTo(57.5);
        assertThat(response.totalAmount()).isEqualTo(response.totalAmountCents() / 100.0);
    }

    private static final class FakeTransactionRepository implements TransactionRepository {
        private Transaction savedTransaction;
        private TransactionId findById;
        private Long findByOwnerId;
        private Category requestedCategory;
        private Long requestedOwnerId;
        private List<Transaction> transactionsToReturn = List.of();
        private Optional<Transaction> transactionToFind = Optional.empty();
        private List<TransactionHistoryEntry> historyToReturn = List.of();
        private TransactionHistoryCriteria lastHistoryFilters;

        @Override
        public Transaction save(Transaction transaction) {
            savedTransaction = transaction;
            TransactionId persistedId = transaction.getId() != null && transaction.getId().id() != null
                    ? transaction.getId()
                    : new TransactionId(99L);
            return new Transaction(
                    persistedId,
                    transaction.getDescription(),
                    transaction.getAmountCents(),
                    transaction.getCategory(),
                    transaction.getOwnerId(),
                    transaction.getOccurredAt()
            );
        }

        @Override
        public Optional<Transaction> findByIdAndOwnerId(TransactionId id, Long ownerId) {
            this.findById = id;
            this.findByOwnerId = ownerId;
            return transactionToFind;
        }

        @Override
        public List<Transaction> findAllByCategoryAndOwnerId(Category category, Long ownerId) {
            requestedCategory = category;
            requestedOwnerId = ownerId;
            return transactionsToReturn;
        }

        @Override
        public List<TransactionHistoryEntry> findHistory(TransactionHistoryCriteria criteria) {
            this.lastHistoryFilters = criteria;
            return historyToReturn;
        }

        @Override
        public DashboardAggregate aggregateByOwnerAndPeriod(Long ownerId, Instant from, Instant to) {
            return new DashboardAggregate(0L, 0L, List.of());
        }

        private Transaction savedTransaction() {
            return savedTransaction;
        }

        private Category requestedCategory() {
            return requestedCategory;
        }

        private TransactionId findById() {
            return findById;
        }

        private Long findByOwnerId() {
            return findByOwnerId;
        }

        private Long requestedOwnerId() {
            return requestedOwnerId;
        }

        private TransactionHistoryCriteria lastHistoryFilters() {
            return lastHistoryFilters;
        }
    }
}
