package dio.budgeting.infraestructure.http.v1;

public class V1ValidationException extends RuntimeException {
    public V1ValidationException(String message) {
        super(message);
    }
}
