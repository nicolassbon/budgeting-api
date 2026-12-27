package dio.budgeting.domain.expense;

public interface ExpenseChangeLogRepository {
    void save(ExpenseChangeLogEntry entry);
}
