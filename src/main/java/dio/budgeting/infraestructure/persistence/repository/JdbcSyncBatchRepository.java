package dio.budgeting.infraestructure.persistence.repository;

import dio.budgeting.domain.Category;
import dio.budgeting.domain.Currency;
import dio.budgeting.domain.Transaction;
import dio.budgeting.domain.TransactionId;
import dio.budgeting.domain.category.UserCategory;
import dio.budgeting.domain.expense.ExpenseChangeLogEntry;
import dio.budgeting.domain.subscription.V1Subscription;
import dio.budgeting.domain.sync.SyncBatchRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

import java.sql.Array;
import java.sql.PreparedStatement;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Repository
public class JdbcSyncBatchRepository implements SyncBatchRepository {

    private static final String SELECT_CATEGORIES_BY_IDS_SQL = """
            SELECT owner_id, id, name, deleted, updated_at
            FROM public.user_category
            WHERE owner_id = ? AND id = ANY(?)
            """;

    private static final String SELECT_EXPENSES_BY_EXTERNAL_IDS_SQL = """
            SELECT id, description, amount, category, owner_id, occurred_at, external_id,
                   currency, category_id, day, deleted, updated_at, client_updated_at
            FROM public.transaction_entity
            WHERE owner_id = ? AND external_id = ANY(?)
            """;

    private static final String SELECT_SUBSCRIPTIONS_BY_IDS_SQL = """
            SELECT id, name, service, account, note, plans::text AS plans, created, ended, deleted, updated_at
            FROM public.user_subscription
            WHERE owner_id = ? AND id = ANY(?)
            """;

    private static final String INSERT_CATEGORY_SQL = """
            INSERT INTO public.user_category (owner_id, id, name, deleted, updated_at)
            VALUES (?, ?, ?, ?, ?)
            """;

    private static final String UPDATE_CATEGORY_SQL = """
            UPDATE public.user_category
            SET name = ?, deleted = ?, updated_at = ?
            WHERE owner_id = ? AND id = ?
            """;

    private static final String INSERT_EXPENSE_SQL = """
            INSERT INTO public.transaction_entity
                (description, amount, category, owner_id, occurred_at, external_id,
                 currency, category_id, day, deleted, updated_at, client_updated_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;

    private static final String UPDATE_EXPENSE_SQL = """
            UPDATE public.transaction_entity
            SET description = ?, amount = ?, category = ?, occurred_at = ?, currency = ?,
                category_id = ?, day = ?, deleted = ?, updated_at = ?, client_updated_at = ?
            WHERE id = ? AND owner_id = ?
            """;

    private static final String INSERT_SUBSCRIPTION_SQL = """
            INSERT INTO public.user_subscription
                (owner_id, id, name, service, account, note, plans, created, ended, deleted, updated_at)
            VALUES (?, ?, ?, ?, ?, ?, CAST(? AS jsonb), ?, ?, ?, ?)
            """;

    private static final String UPDATE_SUBSCRIPTION_SQL = """
            UPDATE public.user_subscription
            SET name = ?, service = ?, account = ?, note = ?, plans = CAST(? AS jsonb),
                created = ?, ended = ?, deleted = ?, updated_at = ?
            WHERE owner_id = ? AND id = ?
            """;

    private static final String INSERT_EXPENSE_CHANGE_LOG_SQL = """
            INSERT INTO public.expense_change_log
                (owner_id, expense_id, outcome, description, amount, currency,
                 category_id, day, deleted, updated_at, logged_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;

    private static final String INSERT_RECORD_CHANGE_LOG_SQL = """
            INSERT INTO public.record_change_log
                (owner_id, kind, record_id, outcome, record, logged_at)
            VALUES (?, ?, ?, ?, CAST(? AS jsonb), ?)
            """;

    private final JdbcTemplate jdbcTemplate;
    private final JsonMapper jsonMapper;

    public JdbcSyncBatchRepository(JdbcTemplate jdbcTemplate, JsonMapper jsonMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.jsonMapper = jsonMapper;
    }

    @Override
    public Map<String, UserCategory> findCategoriesByIds(Long ownerId, Collection<String> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        String[] idArray = ids.toArray(String[]::new);
        Map<String, UserCategory> result = new HashMap<>(ids.size());
        jdbcTemplate.query(con -> {
            PreparedStatement ps = con.prepareStatement(SELECT_CATEGORIES_BY_IDS_SQL);
            ps.setLong(1, ownerId);
            Array sqlArray = con.createArrayOf("text", idArray);
            ps.setArray(2, sqlArray);
            return ps;
        }, rs -> {
            UserCategory category = new UserCategory(
                    rs.getLong("owner_id"),
                    rs.getString("id"),
                    rs.getString("name"),
                    rs.getBoolean("deleted"),
                    rs.getLong("updated_at")
            );
            result.put(category.id(), category);
        });
        return result;
    }

    @Override
    public Map<UUID, Transaction> findExpensesByExternalIds(Long ownerId, Collection<UUID> externalIds) {
        if (externalIds.isEmpty()) {
            return Map.of();
        }
        UUID[] idArray = externalIds.toArray(UUID[]::new);
        Map<UUID, Transaction> result = new HashMap<>(externalIds.size());
        jdbcTemplate.query(con -> {
            PreparedStatement ps = con.prepareStatement(SELECT_EXPENSES_BY_EXTERNAL_IDS_SQL);
            ps.setLong(1, ownerId);
            Array sqlArray = con.createArrayOf("uuid", idArray);
            ps.setArray(2, sqlArray);
            return ps;
        }, rs -> {
            String rawCategory = rs.getString("category");
            Category category = rawCategory == null ? null : Category.valueOf(rawCategory);
            Transaction tx = new Transaction(
                    new TransactionId(rs.getLong("id")),
                    rs.getString("description"),
                    rs.getLong("amount"),
                    category,
                    rs.getLong("owner_id"),
                    rs.getObject("occurred_at", OffsetDateTime.class).toInstant(),
                    rs.getObject("external_id", UUID.class),
                    Currency.valueOf(rs.getString("currency")),
                    rs.getString("category_id"),
                    rs.getObject("day", LocalDate.class),
                    rs.getBoolean("deleted"),
                    rs.getLong("updated_at"),
                    rs.getObject("client_updated_at", Long.class)
            );
            result.put(tx.getExternalId(), tx);
        });
        return result;
    }

    @Override
    public Map<UUID, V1Subscription> findSubscriptionsByIds(Long ownerId, Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        UUID[] idArray = ids.toArray(UUID[]::new);
        Map<UUID, V1Subscription> result = new HashMap<>(ids.size());
        jdbcTemplate.query(con -> {
            PreparedStatement ps = con.prepareStatement(SELECT_SUBSCRIPTIONS_BY_IDS_SQL);
            ps.setLong(1, ownerId);
            Array sqlArray = con.createArrayOf("uuid", idArray);
            ps.setArray(2, sqlArray);
            return ps;
        }, rs -> {
            V1Subscription subscription = new V1Subscription(
                    rs.getObject("id", UUID.class),
                    rs.getString("name"),
                    rs.getString("service"),
                    rs.getString("account"),
                    rs.getString("note"),
                    JpaUserSubscriptionRepository.parsePlans(jsonMapper, rs.getString("plans")),
                    rs.getObject("created", LocalDate.class),
                    rs.getBoolean("ended"),
                    rs.getBoolean("deleted"),
                    rs.getLong("updated_at")
            );
            result.put(subscription.id(), subscription);
        });
        return result;
    }

    @Override
    public void applyBatch(Long ownerId, BatchWrite write) {
        if (write.isEmpty()) {
            return;
        }
        batchInsertCategories(write.categoriesToInsert());
        batchUpdateCategories(write.categoriesToUpdate());
        batchInsertExpenses(write.expensesToInsert());
        batchUpdateExpenses(write.expensesToUpdate());
        batchInsertSubscriptions(ownerId, write.subscriptionsToInsert());
        batchUpdateSubscriptions(ownerId, write.subscriptionsToUpdate());
        batchInsertExpenseChangeLogs(write.expenseChangeLogs());
        batchInsertRecordChangeLogs(ownerId, write.categoryChangeLogs(), write.subscriptionChangeLogs());
    }

    private void batchInsertCategories(List<UserCategory> categories) {
        if (categories.isEmpty()) {
            return;
        }
        jdbcTemplate.batchUpdate(INSERT_CATEGORY_SQL, categories, categories.size(), (ps, category) -> {
            ps.setLong(1, category.ownerId());
            ps.setString(2, category.id());
            ps.setString(3, category.name());
            ps.setBoolean(4, category.deleted());
            ps.setLong(5, category.updatedAt());
        });
    }

    private void batchUpdateCategories(List<UserCategory> categories) {
        if (categories.isEmpty()) {
            return;
        }
        jdbcTemplate.batchUpdate(UPDATE_CATEGORY_SQL, categories, categories.size(), (ps, category) -> {
            ps.setString(1, category.name());
            ps.setBoolean(2, category.deleted());
            ps.setLong(3, category.updatedAt());
            ps.setLong(4, category.ownerId());
            ps.setString(5, category.id());
        });
    }

    private void batchInsertExpenses(List<Transaction> expenses) {
        if (expenses.isEmpty()) {
            return;
        }
        jdbcTemplate.batchUpdate(INSERT_EXPENSE_SQL, expenses, expenses.size(), (ps, tx) -> {
            ps.setString(1, tx.getDescription());
            ps.setLong(2, tx.getAmountCents());
            ps.setString(3, tx.getCategory() == null ? null : tx.getCategory().name());
            ps.setLong(4, tx.getOwnerId());
            ps.setObject(5, tx.getOccurredAt().atOffset(ZoneOffset.UTC));
            ps.setObject(6, tx.getExternalId());
            ps.setString(7, tx.getCurrency().name());
            ps.setString(8, tx.getCategoryId());
            ps.setObject(9, tx.getDay());
            ps.setBoolean(10, tx.isDeleted());
            ps.setLong(11, tx.getUpdatedAt());
            ps.setObject(12, tx.getClientUpdatedAt(), Types.BIGINT);
        });
    }

    private void batchUpdateExpenses(List<Transaction> expenses) {
        if (expenses.isEmpty()) {
            return;
        }
        jdbcTemplate.batchUpdate(UPDATE_EXPENSE_SQL, expenses, expenses.size(), (ps, tx) -> {
            ps.setString(1, tx.getDescription());
            ps.setLong(2, tx.getAmountCents());
            ps.setString(3, tx.getCategory() == null ? null : tx.getCategory().name());
            ps.setObject(4, tx.getOccurredAt().atOffset(ZoneOffset.UTC));
            ps.setString(5, tx.getCurrency().name());
            ps.setString(6, tx.getCategoryId());
            ps.setObject(7, tx.getDay());
            ps.setBoolean(8, tx.isDeleted());
            ps.setLong(9, tx.getUpdatedAt());
            ps.setObject(10, tx.getClientUpdatedAt(), Types.BIGINT);
            ps.setLong(11, tx.getId().id());
            ps.setLong(12, tx.getOwnerId());
        });
    }

    private void batchInsertSubscriptions(Long ownerId, List<V1Subscription> subscriptions) {
        if (subscriptions.isEmpty()) {
            return;
        }
        jdbcTemplate.batchUpdate(INSERT_SUBSCRIPTION_SQL, subscriptions, subscriptions.size(), (ps, sub) -> {
            String plansJson = jsonMapper.writeValueAsString(
                    JpaUserSubscriptionRepository.toPlansJsonNode(jsonMapper, sub.plans())
            );
            ps.setLong(1, ownerId);
            ps.setObject(2, sub.id());
            ps.setString(3, sub.name());
            ps.setString(4, sub.service());
            ps.setString(5, sub.account());
            ps.setString(6, sub.note());
            ps.setString(7, plansJson);
            ps.setObject(8, sub.created());
            ps.setBoolean(9, sub.ended());
            ps.setBoolean(10, sub.deleted());
            ps.setLong(11, sub.updatedAt());
        });
    }

    private void batchUpdateSubscriptions(Long ownerId, List<V1Subscription> subscriptions) {
        if (subscriptions.isEmpty()) {
            return;
        }
        jdbcTemplate.batchUpdate(UPDATE_SUBSCRIPTION_SQL, subscriptions, subscriptions.size(), (ps, sub) -> {
            String plansJson = jsonMapper.writeValueAsString(
                    JpaUserSubscriptionRepository.toPlansJsonNode(jsonMapper, sub.plans())
            );
            ps.setString(1, sub.name());
            ps.setString(2, sub.service());
            ps.setString(3, sub.account());
            ps.setString(4, sub.note());
            ps.setString(5, plansJson);
            ps.setObject(6, sub.created());
            ps.setBoolean(7, sub.ended());
            ps.setBoolean(8, sub.deleted());
            ps.setLong(9, sub.updatedAt());
            ps.setLong(10, ownerId);
            ps.setObject(11, sub.id());
        });
    }

    private void batchInsertExpenseChangeLogs(List<ExpenseChangeLogEntry> logs) {
        if (logs.isEmpty()) {
            return;
        }
        jdbcTemplate.batchUpdate(INSERT_EXPENSE_CHANGE_LOG_SQL, logs, logs.size(), (ps, entry) -> {
            ps.setLong(1, entry.ownerId());
            ps.setObject(2, entry.expenseId());
            ps.setString(3, entry.outcome());
            ps.setString(4, entry.description());
            ps.setLong(5, entry.amountCents());
            ps.setString(6, entry.currency().name());
            ps.setString(7, entry.categoryId());
            ps.setObject(8, entry.day());
            ps.setBoolean(9, entry.deleted());
            ps.setLong(10, entry.updatedAt());
            ps.setObject(11, entry.loggedAt().atOffset(ZoneOffset.UTC));
        });
    }

    private void batchInsertRecordChangeLogs(Long ownerId,
                                             List<CategoryChangeLog> categoryLogs,
                                             List<SubscriptionChangeLog> subscriptionLogs) {
        if (categoryLogs.isEmpty() && subscriptionLogs.isEmpty()) {
            return;
        }
        List<RecordLogRow> rows = new ArrayList<>(categoryLogs.size() + subscriptionLogs.size());
        for (CategoryChangeLog log : categoryLogs) {
            rows.add(new RecordLogRow(
                    "category",
                    log.record().id(),
                    log.outcome(),
                    JpaRecordChangeLogRepository.toCategoryRecordJson(jsonMapper, log.record()),
                    log.loggedAt()
            ));
        }
        for (SubscriptionChangeLog log : subscriptionLogs) {
            rows.add(new RecordLogRow(
                    "subscription",
                    log.record().id().toString(),
                    log.outcome(),
                    JpaRecordChangeLogRepository.toSubscriptionRecordJson(jsonMapper, log.record()),
                    log.loggedAt()
            ));
        }
        jdbcTemplate.batchUpdate(INSERT_RECORD_CHANGE_LOG_SQL, rows, rows.size(), (ps, row) -> {
            ps.setLong(1, ownerId);
            ps.setString(2, row.kind());
            ps.setString(3, row.recordId());
            ps.setString(4, row.outcome());
            ps.setString(5, row.recordJson());
            ps.setObject(6, row.loggedAt().atOffset(ZoneOffset.UTC));
        });
    }

    private record RecordLogRow(
            String kind,
            String recordId,
            String outcome,
            String recordJson,
            Instant loggedAt
    ) {
    }
}
