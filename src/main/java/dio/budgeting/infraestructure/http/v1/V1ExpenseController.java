package dio.budgeting.infraestructure.http.v1;

import dio.budgeting.application.port.in.V1ExpenseUseCase;
import dio.budgeting.application.v1.V1Account;
import dio.budgeting.domain.expense.V1Expense;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

@RestController
@RequestMapping("/v1/expenses")
public class V1ExpenseController {

    private final V1ExpenseUseCase v1ExpenseUseCase;

    public V1ExpenseController(V1ExpenseUseCase v1ExpenseUseCase) {
        this.v1ExpenseUseCase = v1ExpenseUseCase;
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public V1ExpenseListResponse list(
            @RequestParam(value = "from", required = false) String rawFrom,
            @RequestParam(value = "to", required = false) String rawTo,
            @RequestParam(value = "categoryId", required = false) String rawCategoryId,
            Authentication authentication) {
        LocalDate from = V1ExpenseValidator.parseRequiredDay(rawFrom, "from");
        LocalDate to = V1ExpenseValidator.parseRequiredDay(rawTo, "to");
        Optional<String> categoryId = V1ExpenseValidator.parseOptionalCategoryId(rawCategoryId);

        V1Account account = (V1Account) authentication.getPrincipal();
        List<V1ExpenseResponse> items = v1ExpenseUseCase.list(account.id(), from, to, categoryId)
                .stream()
                .map(V1ExpenseResponse::from)
                .toList();
        return new V1ExpenseListResponse(items);
    }

    @PutMapping(value = "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public V1ExpenseResponse put(
            @PathVariable String id,
            @RequestBody JsonNode body,
            Authentication authentication) {
        V1Expense incoming = V1ExpenseValidator.parsePutExpense(id, body);
        V1Account account = (V1Account) authentication.getPrincipal();
        V1Expense stored = v1ExpenseUseCase.put(account.id(), incoming);
        return V1ExpenseResponse.from(stored);
    }

    public record V1ExpenseListResponse(List<V1ExpenseResponse> items) {
    }

    public record V1ExpenseResponse(
            String id,
            String description,
            long amountCents,
            String currency,
            String categoryId,
            String day,
            boolean deleted,
            long updatedAt
    ) {
        static V1ExpenseResponse from(V1Expense expense) {
            return new V1ExpenseResponse(
                    expense.id().toString(),
                    expense.description(),
                    expense.amountCents(),
                    expense.currency().name(),
                    expense.categoryId(),
                    expense.day().toString(),
                    expense.deleted(),
                    expense.updatedAt()
            );
        }
    }
}
