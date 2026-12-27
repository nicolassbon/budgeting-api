package dio.budgeting.infraestructure.http.v1;

import dio.budgeting.application.v1.V1Account;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1")
public class V1MeController {

    @GetMapping("/me")
    public MeResponse me(Authentication authentication) {
        V1Account account = (V1Account) authentication.getPrincipal();
        return new MeResponse(String.valueOf(account.id()), account.email());
    }

    public record MeResponse(String id, String email) {
    }
}
