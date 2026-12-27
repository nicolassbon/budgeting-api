package dio.budgeting.application.port.in;

import dio.budgeting.application.v1.V1Account;

import java.util.UUID;

public interface V1AccountUseCase {
    V1Account resolveOrCreate(UUID sub, String email);
}
