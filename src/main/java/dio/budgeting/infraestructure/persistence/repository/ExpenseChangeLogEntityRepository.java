package dio.budgeting.infraestructure.persistence.repository;

import dio.budgeting.infraestructure.persistence.entity.ExpenseChangeLogEntity;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ExpenseChangeLogEntityRepository extends JpaRepository<ExpenseChangeLogEntity, Long> {
}
