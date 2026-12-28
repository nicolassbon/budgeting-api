package dio.budgeting.domain.sync;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface SyncChangeRepository {
    List<SyncChange> findByOwnerIdAndChangeIdIn(Long ownerId, Collection<UUID> changeIds);

    void saveAll(List<SyncChange> changes);
}
