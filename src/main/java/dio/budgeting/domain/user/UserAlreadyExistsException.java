package dio.budgeting.domain.user;

public class UserAlreadyExistsException extends RuntimeException {

    public UserAlreadyExistsException(Throwable cause) {
        super("User already exists", cause);
    }
}
