package dio.budgeting.application.v1;

public class V1InvalidTokenClaimsException extends RuntimeException {

    public V1InvalidTokenClaimsException(String message) {
        super(message);
    }
}
