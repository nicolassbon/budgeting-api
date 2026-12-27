package dio.budgeting.config;

import dio.budgeting.application.auth.PasswordResetSettings;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties("auth.password-reset")
public record PasswordResetConfigProperties(
        String resetBaseUrl,
        Duration tokenTtl
) {
    public PasswordResetSettings toSettings() {
        return new PasswordResetSettings(resetBaseUrl, tokenTtl);
    }
}
