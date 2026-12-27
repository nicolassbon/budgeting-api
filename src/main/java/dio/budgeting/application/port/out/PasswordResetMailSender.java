package dio.budgeting.application.port.out;

import dio.budgeting.application.auth.PasswordResetEmail;

public interface PasswordResetMailSender {
    void send(PasswordResetEmail email);
}
