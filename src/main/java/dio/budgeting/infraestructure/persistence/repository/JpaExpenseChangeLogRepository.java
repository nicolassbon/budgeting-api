package dio.budgeting.infraestructure.persistence.repository;

import dio.budgeting.domain.expense.ExpenseChangeLogEntry;
import dio.budgeting.domain.expense.ExpenseChangeLogRepository;
import dio.budgeting.infraestructure.persistence.entity.ExpenseChangeLogEntity;
import org.springframework.stereotype.Repository;

@Repository
public class JpaExpenseChangeLogRepository implements ExpenseChangeLogRepository {

    private final ExpenseChangeLogEntityRepository repository;

    public JpaExpenseChangeLogRepository(ExpenseChangeLogEntityRepository repository) {
        this.repository = repository;
    }

    @Override
    public void save(ExpenseChangeLogEntry entry) {
        repository.save(ExpenseChangeLogEntity.from(entry));
    }
}
