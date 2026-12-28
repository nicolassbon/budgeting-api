package dio.budgeting.infraestructure.persistence.repository;

import dio.budgeting.domain.sync.SyncChange;
import dio.budgeting.domain.sync.SyncChangeRepository;
import dio.budgeting.infraestructure.persistence.entity.SyncChangeEntity;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

@Repository
public class JpaSyncChangeRepository implements SyncChangeRepository {

    private final SyncChangeEntityRepository repository;
    private final EntityManager entityManager;

    public JpaSyncChangeRepository(SyncChangeEntityRepository repository, EntityManager entityManager) {
        this.repository = repository;
        this.entityManager = entityManager;
    }

    @Override
    public List<SyncChange> findByOwnerIdAndChangeIdIn(Long ownerId, Collection<UUID> changeIds) {
        if (changeIds.isEmpty()) {
            return List.of();
        }
        return repository.findByOwnerIdAndChangeIdIn(ownerId, changeIds).stream()
                .map(SyncChangeEntity::toDomain)
                .toList();
    }

    @Override
    public void saveAll(List<SyncChange> changes) {
        if (changes.isEmpty()) {
            return;
        }
        for (SyncChange change : changes) {
            entityManager.persist(SyncChangeEntity.from(change));
        }
    }
}
