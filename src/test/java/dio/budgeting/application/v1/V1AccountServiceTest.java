package dio.budgeting.application.v1;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import dio.budgeting.application.port.out.PasswordHasher;
import dio.budgeting.application.port.out.TransactionRunner;
import dio.budgeting.domain.category.UserCategory;
import dio.budgeting.domain.category.UserCategoryRepository;
import dio.budgeting.domain.user.User;
import dio.budgeting.domain.user.UserAlreadyExistsException;
import dio.budgeting.domain.user.UserRepository;
import dio.budgeting.domain.user.UserRole;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class V1AccountServiceTest {

    private static final PasswordHasher FAKE_HASHER = raw -> "hashed:" + raw;
    private static final TransactionRunner DIRECT_RUNNER = new TransactionRunner() {
        @Override
        public <T> T execute(Supplier<T> action) {
            return action.get();
        }

        @Override
        public <T> T executeReadOnly(Supplier<T> action) {
            return action.get();
        }
    };

    @Test
    void shouldCreateAccountWithNormalizedEmailRandomPasswordAnd18ContractCategories() {
        var userRepository = new InMemoryUserRepository();
        var categoryRepository = new InMemoryUserCategoryRepository();
        var service = new V1AccountService(userRepository, categoryRepository, FAKE_HASHER, DIRECT_RUNNER);
        UUID sub = UUID.randomUUID();

        V1Account account = service.resolveOrCreate(sub, "  Person@Example.COM ");

        assertThat(account.id()).isEqualTo(1L);
        assertThat(account.email()).isEqualTo("person@example.com");
        assertThat(account.sub()).isEqualTo(sub);

        User stored = userRepository.findBySub(sub).orElseThrow();
        assertThat(stored.password()).startsWith("hashed:");
        assertThat(stored.password().length()).isGreaterThan("hashed:".length() + 20);
        assertThat(stored.role()).isEqualTo(UserRole.USER);

        List<UserCategory> categories = categoryRepository.findByOwnerId(account.id());
        assertThat(categories).hasSize(18);
        assertThat(categories).containsExactlyInAnyOrder(
                new UserCategory(1L, "comida", "Comida", false, 0L),
                new UserCategory(1L, "supermercado", "Supermercado", false, 0L),
                new UserCategory(1L, "farmacia", "Farmacia", false, 0L),
                new UserCategory(1L, "ropa", "Ropa", false, 0L),
                new UserCategory(1L, "transporte", "Transporte", false, 0L),
                new UserCategory(1L, "vivienda", "Vivienda", false, 0L),
                new UserCategory(1L, "hogar", "Hogar", false, 0L),
                new UserCategory(1L, "servicios", "Servicios", false, 0L),
                new UserCategory(1L, "entretenimiento", "Entretenimiento", false, 0L),
                new UserCategory(1L, "educacion", "Educación", false, 0L),
                new UserCategory(1L, "salud", "Salud", false, 0L),
                new UserCategory(1L, "cuidado-personal", "Cuidado personal", false, 0L),
                new UserCategory(1L, "mascotas", "Mascotas", false, 0L),
                new UserCategory(1L, "suscripciones", "Suscripciones", false, 0L),
                new UserCategory(1L, "regalos", "Regalos", false, 0L),
                new UserCategory(1L, "impuestos", "Impuestos", false, 0L),
                new UserCategory(1L, "deudas", "Deudas", false, 0L),
                new UserCategory(1L, "otros", "Otros", false, 0L)
        );
    }

    @Test
    void shouldReturnExistingAccountWithoutDuplicatingCategories() {
        var userRepository = new InMemoryUserRepository();
        var categoryRepository = new InMemoryUserCategoryRepository();
        var service = new V1AccountService(userRepository, categoryRepository, FAKE_HASHER, DIRECT_RUNNER);
        UUID sub = UUID.randomUUID();

        V1Account first = service.resolveOrCreate(sub, "repeat@example.com");
        V1Account second = service.resolveOrCreate(sub, "REPEAT@example.com");

        assertThat(second).isEqualTo(first);
        assertThat(categoryRepository.findByOwnerId(first.id())).hasSize(18);
    }

    @Test
    void shouldRejectEmailConflictWithExistingUserHavingNoSubOrDifferentSubAndLogWithoutPii() {
        UUID otherSub = UUID.randomUUID();
        UUID incomingSub = UUID.randomUUID();
        String existingEmail = "taken@example.com";

        for (UUID existingSub : new UUID[]{null, otherSub}) {
            var userRepository = new InMemoryUserRepository();
            userRepository.save(new User(null, existingEmail, "hashed:existing", UserRole.USER, null, existingSub));
            var categoryRepository = new InMemoryUserCategoryRepository();
            var service = new V1AccountService(userRepository, categoryRepository, FAKE_HASHER, DIRECT_RUNNER);

            Logger logger = (Logger) LoggerFactory.getLogger(V1AccountService.class);
            ListAppender<ILoggingEvent> appender = new ListAppender<>();
            appender.start();
            logger.addAppender(appender);
            try {
                assertThatThrownBy(() -> service.resolveOrCreate(incomingSub, existingEmail.toUpperCase()))
                        .isInstanceOf(V1AccountConflictException.class);
            } finally {
                logger.detachAppender(appender);
            }

            assertThat(userRepository.findBySub(incomingSub)).isEmpty();
            assertThat(userRepository.findByEmail(existingEmail).orElseThrow().sub()).isEqualTo(existingSub);
            assertThat(categoryRepository.allCategories).isEmpty();

            List<ILoggingEvent> warnings = appender.list.stream()
                    .filter(event -> event.getLevel().isGreaterOrEqual(Level.WARN))
                    .toList();
            assertThat(warnings).isNotEmpty();
            assertThat(warnings).allSatisfy(event -> {
                assertThat(event.getFormattedMessage()).doesNotContain(existingEmail);
                assertThat(event.getFormattedMessage()).doesNotContain(incomingSub.toString());
            });
        }
    }

    @Test
    void shouldRecoverFromConcurrentFirstRequestForSameSub() {
        UUID sub = UUID.randomUUID();
        User createdByConcurrentRequest = new User(42L, "race@example.com", "hashed:other", UserRole.USER, null, sub);
        var userRepository = new InMemoryUserRepository() {
            private boolean simulateRace = true;

            @Override
            public User save(User user) {
                if (simulateRace) {
                    simulateRace = false;
                    super.save(createdByConcurrentRequest);
                    throw new UserAlreadyExistsException(new RuntimeException("duplicate sub"));
                }
                return super.save(user);
            }
        };
        var categoryRepository = new InMemoryUserCategoryRepository();
        var service = new V1AccountService(userRepository, categoryRepository, FAKE_HASHER, DIRECT_RUNNER);

        V1Account account = service.resolveOrCreate(sub, "race@example.com");

        assertThat(account.id()).isEqualTo(42L);
        assertThat(account.sub()).isEqualTo(sub);
    }

    @Test
    void shouldReturnAccountWithoutConflictWhenSameSubCommitsBetweenSubAndEmailReads() {
        UUID sub = UUID.randomUUID();
        User concurrentUser = new User(77L, "interleaved@example.com", "hashed:other", UserRole.USER, null, sub);
        var userRepository = new InMemoryUserRepository() {
            @Override
            public Optional<User> findByEmail(String email) {
                super.save(concurrentUser);
                return super.findByEmail(email);
            }
        };
        var service = new V1AccountService(userRepository, new InMemoryUserCategoryRepository(), FAKE_HASHER, DIRECT_RUNNER);

        Logger logger = (Logger) LoggerFactory.getLogger(V1AccountService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            V1Account account = service.resolveOrCreate(sub, "interleaved@example.com");
            assertThat(account.id()).isEqualTo(77L);
            assertThat(account.sub()).isEqualTo(sub);
        } finally {
            logger.detachAppender(appender);
        }

        assertThat(appender.list).noneMatch(e -> e.getLevel().isGreaterOrEqual(Level.WARN));
    }

    @Test
    void shouldRejectMissingSubOrBlankEmail() {
        var service = new V1AccountService(
                new InMemoryUserRepository(),
                new InMemoryUserCategoryRepository(),
                FAKE_HASHER,
                DIRECT_RUNNER
        );

        assertThatThrownBy(() -> service.resolveOrCreate(null, "a@example.com"))
                .isInstanceOf(V1InvalidTokenClaimsException.class);
        assertThatThrownBy(() -> service.resolveOrCreate(UUID.randomUUID(), null))
                .isInstanceOf(V1InvalidTokenClaimsException.class);
        assertThatThrownBy(() -> service.resolveOrCreate(UUID.randomUUID(), "   "))
                .isInstanceOf(V1InvalidTokenClaimsException.class);
    }

    private static class InMemoryUserRepository implements UserRepository {
        private final Map<Long, User> byId = new HashMap<>();
        private long nextId = 1L;

        @Override
        public Optional<User> findById(Long id) {
            return Optional.ofNullable(byId.get(id));
        }

        @Override
        public Optional<User> findByEmail(String email) {
            return byId.values().stream().filter(user -> user.email().equals(email)).findFirst();
        }

        @Override
        public Optional<User> findBySub(UUID sub) {
            return byId.values().stream().filter(user -> sub.equals(user.sub())).findFirst();
        }

        @Override
        public User save(User user) {
            User stored = user.id() == null
                    ? new User(nextId++, user.email(), user.password(), user.role(), user.weeklyBudgetAmount(), user.sub())
                    : user;
            byId.put(stored.id(), stored);
            return stored;
        }
    }

    private static final class InMemoryUserCategoryRepository implements UserCategoryRepository {
        private final List<UserCategory> allCategories = new ArrayList<>();

        @Override
        public void saveAll(List<UserCategory> categories) {
            allCategories.addAll(categories);
        }

        @Override
        public List<UserCategory> findByOwnerId(Long ownerId) {
            return allCategories.stream().filter(c -> c.ownerId().equals(ownerId)).toList();
        }

        @Override
        public Optional<UserCategory> findByOwnerIdAndId(Long ownerId, String id) {
            return allCategories.stream()
                    .filter(c -> c.ownerId().equals(ownerId) && c.id().equals(id))
                    .findFirst();
        }

        @Override
        public UserCategory save(UserCategory category) {
            allCategories.removeIf(c -> c.ownerId().equals(category.ownerId()) && c.id().equals(category.id()));
            allCategories.add(category);
            return category;
        }
    }
}
