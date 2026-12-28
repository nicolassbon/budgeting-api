package dio.budgeting.application.port.in;

import dio.budgeting.application.v1.V1SyncChangeCommand;
import dio.budgeting.application.v1.V1SyncResult;

import java.util.List;

public interface V1SyncUseCase {
    V1SyncResult sync(Long ownerId, long cursor, List<V1SyncChangeCommand> changes);
}
