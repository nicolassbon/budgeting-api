package dio.budgeting.infraestructure.http.v1;

import dio.budgeting.application.port.in.V1SubscriptionUseCase;
import dio.budgeting.application.v1.V1Account;
import dio.budgeting.application.v1.V1SubscriptionService;
import dio.budgeting.domain.subscription.SubscriptionCharge;
import dio.budgeting.domain.subscription.SubscriptionPlan;
import dio.budgeting.domain.subscription.V1Subscription;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;

@RestController
@RequestMapping("/v1/subscriptions")
public class V1SubscriptionController {

    private final V1SubscriptionUseCase v1SubscriptionUseCase;

    public V1SubscriptionController(V1SubscriptionUseCase v1SubscriptionUseCase) {
        this.v1SubscriptionUseCase = v1SubscriptionUseCase;
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public V1SubscriptionListResponse list(Authentication authentication) {
        V1Account account = (V1Account) authentication.getPrincipal();
        List<V1SubscriptionResponse> items = v1SubscriptionUseCase.list(account.id()).stream()
                .map(V1SubscriptionResponse::from)
                .toList();
        return new V1SubscriptionListResponse(items);
    }

    @GetMapping(value = "/charges", produces = MediaType.APPLICATION_JSON_VALUE)
    public V1ChargeListResponse listCharges(
            @RequestParam(value = "from", required = false) String rawFrom,
            @RequestParam(value = "to", required = false) String rawTo,
            Authentication authentication) {
        LocalDate from = V1ExpenseValidator.parseRequiredDay(rawFrom, "from");
        LocalDate to = V1ExpenseValidator.parseRequiredDay(rawTo, "to");
        if (!from.isAfter(to) && ChronoUnit.DAYS.between(from, to) >= V1SubscriptionService.MAX_CHARGE_RANGE_DAYS) {
            throw new V1ValidationException(
                    "Invalid field: to (range from to must not exceed " + V1SubscriptionService.MAX_CHARGE_RANGE_DAYS + " days)"
            );
        }

        V1Account account = (V1Account) authentication.getPrincipal();
        List<V1ChargeResponse> items = v1SubscriptionUseCase.listCharges(account.id(), from, to).stream()
                .map(V1ChargeResponse::from)
                .toList();
        return new V1ChargeListResponse(items);
    }

    public record V1SubscriptionListResponse(List<V1SubscriptionResponse> items) {
    }

    public record V1SubscriptionResponse(
            String id,
            String name,
            String service,
            String account,
            String note,
            List<V1PlanResponse> plans,
            String created,
            boolean ended,
            boolean deleted,
            long updatedAt
    ) {
        static V1SubscriptionResponse from(V1Subscription subscription) {
            return new V1SubscriptionResponse(
                    subscription.id().toString(),
                    subscription.name(),
                    subscription.service(),
                    subscription.account(),
                    subscription.note(),
                    subscription.plans().stream().map(V1PlanResponse::from).toList(),
                    subscription.created().toString(),
                    subscription.ended(),
                    subscription.deleted(),
                    subscription.updatedAt()
            );
        }
    }

    public record V1PlanResponse(
            String from,
            boolean paused,
            long amountCents,
            String currency,
            String every,
            String start,
            Integer freeEvery,
            Integer instalments
    ) {
        static V1PlanResponse from(SubscriptionPlan plan) {
            return new V1PlanResponse(
                    plan.from().toString(),
                    plan.paused(),
                    plan.amountCents(),
                    plan.currency().name(),
                    plan.every().wireValue(),
                    plan.start().toString(),
                    plan.freeEvery(),
                    plan.instalments()
            );
        }
    }

    public record V1ChargeListResponse(List<V1ChargeResponse> items) {
    }

    public record V1ChargeResponse(
            String subscriptionId,
            String name,
            String day,
            long amountCents,
            String currency,
            Integer instalmentsLeft
    ) {
        static V1ChargeResponse from(SubscriptionCharge charge) {
            return new V1ChargeResponse(
                    charge.subscriptionId().toString(),
                    charge.name(),
                    charge.day().toString(),
                    charge.amountCents(),
                    charge.currency().name(),
                    charge.instalmentsLeft()
            );
        }
    }
}
