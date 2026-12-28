package dio.budgeting.infraestructure.persistence.repository;

import dio.budgeting.application.v1.V1ExpenseService;
import dio.budgeting.domain.Currency;
import dio.budgeting.domain.category.V1Category;
import dio.budgeting.domain.expense.V1Expense;
import dio.budgeting.domain.subscription.V1Subscription;
import dio.budgeting.domain.sync.SyncReadRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

@Repository
public class JpaSyncReadRepository implements SyncReadRepository {

    @PersistenceContext
    private EntityManager entityManager;

    private final JsonMapper jsonMapper;

    public JpaSyncReadRepository(JsonMapper jsonMapper) {
        this.jsonMapper = jsonMapper;
    }

    @Override
    public void flush() {
        entityManager.flush();
    }

    @Override
    public long readOwnerRevision(Long ownerId) {
        Number result = (Number) entityManager.createNativeQuery(
                        "SELECT revision FROM public.app_user WHERE id = :ownerId"
                )
                .setParameter("ownerId", ownerId)
                .getSingleResult();
        return result.longValue();
    }

    @Override
    @SuppressWarnings("unchecked")
    public List<RevisionedCategory> findCategoriesAfterRevision(Long ownerId, long cursor, int limit) {
        if (limit <= 0) {
            return List.of();
        }
        List<Object[]> rows = entityManager.createNativeQuery("""
                        SELECT id, name, deleted, updated_at, revision
                        FROM public.user_category
                        WHERE owner_id = :ownerId
                          AND revision > :cursor
                        ORDER BY revision ASC
                        LIMIT :limit
                        """)
                .setParameter("ownerId", ownerId)
                .setParameter("cursor", cursor)
                .setParameter("limit", limit)
                .getResultList();
        return rows.stream().map(JpaSyncReadRepository::toRevisionedCategory).toList();
    }

    @Override
    @SuppressWarnings("unchecked")
    public List<RevisionedExpense> findExpensesAfterRevision(Long ownerId, long cursor, int limit) {
        if (limit <= 0) {
            return List.of();
        }
        List<Object[]> rows = entityManager.createNativeQuery("""
                        SELECT external_id, description, amount, currency, category_id, to_char(day, 'YYYY-MM-DD'), deleted, updated_at, revision
                        FROM public.transaction_entity
                        WHERE owner_id = :ownerId
                          AND revision > :cursor
                          AND amount >= :minAmount
                          AND amount <= :maxAmount
                        ORDER BY revision ASC
                        LIMIT :limit
                        """)
                .setParameter("ownerId", ownerId)
                .setParameter("cursor", cursor)
                .setParameter("minAmount", V1ExpenseService.MIN_AMOUNT_CENTS)
                .setParameter("maxAmount", V1ExpenseService.MAX_AMOUNT_CENTS)
                .setParameter("limit", limit)
                .getResultList();
        return rows.stream().map(JpaSyncReadRepository::toRevisionedExpense).toList();
    }

    @Override
    @SuppressWarnings("unchecked")
    public List<RevisionedSubscription> findSubscriptionsAfterRevision(Long ownerId, long cursor, int limit) {
        if (limit <= 0) {
            return List.of();
        }
        List<Object[]> rows = entityManager.createNativeQuery("""
                        SELECT id, name, service, account, note, plans::text, to_char(created, 'YYYY-MM-DD'), ended, deleted, updated_at, revision
                        FROM public.user_subscription
                        WHERE owner_id = :ownerId
                          AND revision > :cursor
                        ORDER BY revision ASC
                        LIMIT :limit
                        """)
                .setParameter("ownerId", ownerId)
                .setParameter("cursor", cursor)
                .setParameter("limit", limit)
                .getResultList();
        return rows.stream().map(this::toRevisionedSubscription).toList();
    }

    @Override
    @SuppressWarnings("unchecked")
    public List<RevisionedCategory> findCategoriesByIds(Long ownerId, Collection<String> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        List<Object[]> rows = entityManager.createNativeQuery("""
                        SELECT id, name, deleted, updated_at, revision
                        FROM public.user_category
                        WHERE owner_id = :ownerId
                          AND id IN (:ids)
                        ORDER BY revision ASC
                        """)
                .setParameter("ownerId", ownerId)
                .setParameter("ids", ids)
                .getResultList();
        return rows.stream().map(JpaSyncReadRepository::toRevisionedCategory).toList();
    }

    @Override
    @SuppressWarnings("unchecked")
    public List<RevisionedExpense> findExpensesByIds(Long ownerId, Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        List<Object[]> rows = entityManager.createNativeQuery("""
                        SELECT external_id, description, amount, currency, category_id, to_char(day, 'YYYY-MM-DD'), deleted, updated_at, revision
                        FROM public.transaction_entity
                        WHERE owner_id = :ownerId
                          AND external_id IN (:ids)
                          AND amount >= :minAmount
                          AND amount <= :maxAmount
                        ORDER BY revision ASC
                        """)
                .setParameter("ownerId", ownerId)
                .setParameter("ids", ids)
                .setParameter("minAmount", V1ExpenseService.MIN_AMOUNT_CENTS)
                .setParameter("maxAmount", V1ExpenseService.MAX_AMOUNT_CENTS)
                .getResultList();
        return rows.stream().map(JpaSyncReadRepository::toRevisionedExpense).toList();
    }

    @Override
    @SuppressWarnings("unchecked")
    public List<RevisionedSubscription> findSubscriptionsByIds(Long ownerId, Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        List<Object[]> rows = entityManager.createNativeQuery("""
                        SELECT id, name, service, account, note, plans::text, to_char(created, 'YYYY-MM-DD'), ended, deleted, updated_at, revision
                        FROM public.user_subscription
                        WHERE owner_id = :ownerId
                          AND id IN (:ids)
                        ORDER BY revision ASC
                        """)
                .setParameter("ownerId", ownerId)
                .setParameter("ids", ids)
                .getResultList();
        return rows.stream().map(this::toRevisionedSubscription).toList();
    }

    private static RevisionedCategory toRevisionedCategory(Object[] row) {
        String id = (String) row[0];
        String name = (String) row[1];
        boolean deleted = (Boolean) row[2];
        long updatedAt = ((Number) row[3]).longValue();
        long revision = ((Number) row[4]).longValue();
        return new RevisionedCategory(revision, new V1Category(id, name, deleted, updatedAt));
    }

    private static RevisionedExpense toRevisionedExpense(Object[] row) {
        UUID id = toUuid(row[0]);
        String description = V1ExpenseService.sanitizeDescription((String) row[1]);
        long amountCents = ((Number) row[2]).longValue();
        Currency currency = Currency.valueOf((String) row[3]);
        String categoryId = (String) row[4];
        LocalDate day = toLocalDate(row[5]);
        boolean deleted = (Boolean) row[6];
        long updatedAt = ((Number) row[7]).longValue();
        long revision = ((Number) row[8]).longValue();
        return new RevisionedExpense(
                revision,
                new V1Expense(id, description, amountCents, currency, categoryId, day, deleted, updatedAt)
        );
    }

    private RevisionedSubscription toRevisionedSubscription(Object[] row) {
        UUID id = toUuid(row[0]);
        String name = (String) row[1];
        String service = (String) row[2];
        String account = (String) row[3];
        String note = (String) row[4];
        String plansJson = (String) row[5];
        LocalDate created = toLocalDate(row[6]);
        boolean ended = (Boolean) row[7];
        boolean deleted = (Boolean) row[8];
        long updatedAt = ((Number) row[9]).longValue();
        long revision = ((Number) row[10]).longValue();
        return new RevisionedSubscription(
                revision,
                new V1Subscription(
                        id,
                        name,
                        service,
                        account,
                        note,
                        JpaUserSubscriptionRepository.parsePlans(jsonMapper, plansJson),
                        created,
                        ended,
                        deleted,
                        updatedAt
                )
        );
    }

    private static UUID toUuid(Object value) {
        if (value instanceof UUID uuid) {
            return uuid;
        }
        return UUID.fromString(value.toString());
    }

    private static LocalDate toLocalDate(Object value) {
        if (value instanceof LocalDate localDate) {
            return localDate;
        }
        return LocalDate.parse(value.toString());
    }
}
