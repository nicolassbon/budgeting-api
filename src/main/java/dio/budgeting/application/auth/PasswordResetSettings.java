package dio.budgeting.application.auth;

import java.time.Duration;

public record PasswordResetSettings(
        String resetBaseUrl,
        Duration tokenTtl
) {
    public PasswordResetSettings {
        if (resetBaseUrl == null || resetBaseUrl.isBlank()) {
            resetBaseUrl = "http://localhost:5173/reset-password";
        }
        if (tokenTtl == null) {
            tokenTtl = Duration.ofMinutes(30);
        }
    }
}
