package dio.budgeting.infraestructure.persistence.repository;

import dio.budgeting.infraestructure.persistence.entity.RecordChangeLogEntity;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RecordChangeLogEntityRepository extends JpaRepository<RecordChangeLogEntity, Long> {
}
