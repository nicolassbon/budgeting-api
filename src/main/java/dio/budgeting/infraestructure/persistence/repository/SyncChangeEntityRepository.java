package dio.budgeting.infraestructure.persistence.repository;

import dio.budgeting.infraestructure.persistence.entity.SyncChangeEntity;
import dio.budgeting.infraestructure.persistence.entity.SyncChangeId;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface SyncChangeEntityRepository extends JpaRepository<SyncChangeEntity, SyncChangeId> {
    List<SyncChangeEntity> findByOwnerIdAndChangeIdIn(Long ownerId, Collection<UUID> changeIds);
}
