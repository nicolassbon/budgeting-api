package dio.budgeting.application.port.in;

public interface PasswordResetUseCase {
    void requestReset(String email);

    void resetPassword(String rawToken, String newPassword);
}
