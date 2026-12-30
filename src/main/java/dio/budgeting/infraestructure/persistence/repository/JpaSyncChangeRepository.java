package dio.budgeting.infraestructure.persistence.repository;

import dio.budgeting.domain.sync.SyncChange;
import dio.budgeting.domain.sync.SyncChangeRepository;
import dio.budgeting.infraestructure.persistence.entity.SyncChangeEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

@Repository
public class JpaSyncChangeRepository implements SyncChangeRepository {

    private static final String INSERT_SYNC_CHANGE_SQL = """
            INSERT INTO public.sync_change (owner_id, change_id, kind, record_id, status, reason)
            VALUES (?, ?, ?, ?, ?, ?)
            """;

    private final SyncChangeEntityRepository repository;
    private final JdbcTemplate jdbcTemplate;

    public JpaSyncChangeRepository(SyncChangeEntityRepository repository, JdbcTemplate jdbcTemplate) {
        this.repository = repository;
        this.jdbcTemplate = jdbcTemplate;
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
        jdbcTemplate.batchUpdate(INSERT_SYNC_CHANGE_SQL, changes, changes.size(), (ps, change) -> {
            ps.setLong(1, change.ownerId());
            ps.setObject(2, change.changeId());
            ps.setString(3, change.kind() == null ? null : change.kind().wireValue());
            ps.setString(4, change.recordId());
            ps.setString(5, change.status().wireValue());
            ps.setString(6, change.reason());
        });
    }
}
