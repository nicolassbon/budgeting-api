package dio.budgeting.application.port.out;

public interface PasswordHasher {
    String encode(String rawPassword);
}
