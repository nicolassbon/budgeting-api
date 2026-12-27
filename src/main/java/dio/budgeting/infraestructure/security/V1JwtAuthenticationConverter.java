package dio.budgeting.infraestructure.security;

import dio.budgeting.application.port.in.V1AccountUseCase;
import dio.budgeting.application.v1.V1Account;
import dio.budgeting.application.v1.V1AccountConflictException;
import dio.budgeting.application.v1.V1InvalidTokenClaimsException;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

import java.util.UUID;
import java.util.regex.Pattern;

@Component
public class V1JwtAuthenticationConverter implements Converter<Jwt, AbstractAuthenticationToken> {

    private static final Pattern STRICT_UUID_PATTERN = Pattern.compile(
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$"
    );

    private final V1AccountUseCase v1AccountUseCase;

    public V1JwtAuthenticationConverter(V1AccountUseCase v1AccountUseCase) {
        this.v1AccountUseCase = v1AccountUseCase;
    }

    @Override
    public AbstractAuthenticationToken convert(Jwt jwt) {
        if (jwt.getExpiresAt() == null) {
            throw new BadCredentialsException("Missing token expiration");
        }
        UUID sub = parseStrictUuid(jwt.getSubject());
        Object emailClaim = jwt.getClaim("email");
        if (!(emailClaim instanceof String email) || email.isBlank()) {
            throw new BadCredentialsException("Invalid token claims");
        }

        try {
            V1Account account = v1AccountUseCase.resolveOrCreate(sub, email);
            return new V1AuthenticationToken(account, jwt);
        } catch (V1AccountConflictException | V1InvalidTokenClaimsException ex) {
            throw new BadCredentialsException("Authentication rejected", ex);
        }
    }

    private static UUID parseStrictUuid(String subject) {
        if (subject == null || !STRICT_UUID_PATTERN.matcher(subject).matches()) {
            throw new BadCredentialsException("Invalid token subject");
        }
        return UUID.fromString(subject);
    }
}
