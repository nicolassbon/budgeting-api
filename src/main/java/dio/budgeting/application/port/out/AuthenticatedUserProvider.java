package dio.budgeting.application.port.out;

public interface AuthenticatedUserProvider {
    Long requireCurrentUserId();
}
