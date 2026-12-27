package dio.budgeting.application.port.in;

import dio.budgeting.application.input.PersistTransactionInput;
import dio.budgeting.application.input.TransactionHistoryFilters;
import dio.budgeting.application.output.TransactionHistoryResponse;
import dio.budgeting.application.output.TransactionOutput;
import dio.budgeting.domain.Category;

import java.util.List;

public interface TransactionUseCase {
    TransactionOutput create(PersistTransactionInput input);

    TransactionOutput update(Long transactionId, PersistTransactionInput input);

    List<TransactionOutput> findAllByCategory(Category category);

    TransactionHistoryResponse findHistory(TransactionHistoryFilters filters);
}
