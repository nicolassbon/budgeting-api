package dio.budgeting.infraestructure.ai;

import dio.budgeting.application.input.PersistTransactionInput;
import dio.budgeting.application.output.TransactionOutput;
import dio.budgeting.application.port.in.TransactionUseCase;
import dio.budgeting.domain.Category;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;

@Component
public class TransactionTools {

    private final TransactionUseCase transactionUseCase;

    public TransactionTools(TransactionUseCase transactionUseCase) {
        this.transactionUseCase = transactionUseCase;
    }

    @Tool(name = "persist-transaction", description = "Persiste una nueva transacción financiera")
    public TransactionOutput create(PersistTransactionToolInput input) {
        return transactionUseCase.create(input.toInput());
    }

    @Tool(name = "list-transactions-by-category", description = "Lista transacciones financieras por categoría")
    public List<TransactionOutput> findAllByCategory(@ToolParam(description = "Categoría de una transacción") Category category) {
        return transactionUseCase.findAllByCategory(category);
    }

    public record PersistTransactionToolInput(
            @ToolParam(description = "Descripción del gasto") String description,
            @ToolParam(description = "Valor del gasto (en centavos)") long amount,
            @ToolParam(description = "Categoria de una transacción") Category category,
            @ToolParam(description = "Fecha y hora opcional de la transacción en formato ISO-8601 (UTC)") Instant occurredAt
    ) {
        public PersistTransactionInput toInput() {
            return PersistTransactionInput.of(description, amount, category, occurredAt);
        }
    }
}
