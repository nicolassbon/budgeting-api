package dio.budgeting.infraestructure.ai;

import dio.budgeting.application.TransactionService;
import dio.budgeting.domain.TransactionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.execution.DefaultToolExecutionExceptionProcessor;
import org.springframework.ai.tool.execution.ToolExecutionException;

import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class TransactionToolsTest {

    @Test
    void shouldTellTheModelWhenTheAmountIsOutOfRange() {
        TransactionRepository repository = mock(TransactionRepository.class);
        TransactionTools tools = new TransactionTools(new TransactionService(repository, () -> 42L));
        ToolCallback persist = Arrays.stream(ToolCallbacks.from(tools))
                .filter(callback -> callback.getToolDefinition().name().equals("persist-transaction"))
                .findFirst()
                .orElseThrow();

        ToolExecutionException error = catchThrowableOfType(ToolExecutionException.class, () -> persist.call(
                "{\"input\":{\"description\":\"Cafe\",\"amount\":0,\"category\":\"COMIDA\"}}"));

        assertThat(new DefaultToolExecutionExceptionProcessor(false).process(error))
                .isEqualTo("Transaction amount is out of range");
        verifyNoInteractions(repository);
    }
}
