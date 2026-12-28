package dio.budgeting.infraestructure.http.v1;

public class V1PayloadTooLargeException extends RuntimeException {
    public V1PayloadTooLargeException(String message) {
        super(message);
    }
}
