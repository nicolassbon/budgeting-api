package dio.budgeting.infraestructure.security;

import dio.budgeting.application.v1.V1Account;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

import java.util.List;

public class V1AuthenticationToken extends AbstractAuthenticationToken {

    private final V1Account account;
    private final Jwt jwt;

    public V1AuthenticationToken(V1Account account, Jwt jwt) {
        super(List.of(new SimpleGrantedAuthority("ROLE_USER")));
        this.account = account;
        this.jwt = jwt;
        setAuthenticated(true);
    }

    @Override
    public Object getCredentials() {
        return jwt;
    }

    @Override
    public V1Account getPrincipal() {
        return account;
    }

    @Override
    public String getName() {
        return account.email();
    }
}
