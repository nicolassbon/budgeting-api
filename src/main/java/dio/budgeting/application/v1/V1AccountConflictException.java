package dio.budgeting.application.v1;

public class V1AccountConflictException extends RuntimeException {

    public V1AccountConflictException() {
        super("Account email conflict");
    }
}
