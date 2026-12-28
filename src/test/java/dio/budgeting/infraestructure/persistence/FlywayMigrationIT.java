package dio.budgeting.infraestructure.persistence;

import dio.budgeting.BudgetingApplication;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class FlywayMigrationIT {

    @Container
    private static final PostgreSQLContainer<?> POSTGRESQL = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("budgeting")
            .withUsername("app")
            .withPassword("app");

    @Test
    void should_applyVersionedMigrationOnStartup_when_schemaHistoryMissing() throws SQLException {
        String databaseName = createDatabase();

        try (ConfigurableApplicationContext context = startBudgetingApplication(databaseName)) {
            assertThat(context.isActive()).isTrue();
        }

        assertThat(readAppliedVersions(databaseName)).containsExactly("1", "2", "3", "4", "5", "6", "7", "8", "9", "10");
        assertThat(readColumns(databaseName)).containsExactly(
                new ColumnState("id", "bigint", "NO", "YES"),
                new ColumnState("description", "character varying", "YES", "NO"),
                new ColumnState("amount", "bigint", "NO", "NO"),
                new ColumnState("category", "character varying", "YES", "NO"),
                new ColumnState("owner_id", "bigint", "YES", "NO"),
                new ColumnState("occurred_at", "timestamp with time zone", "NO", "NO"),
                new ColumnState("external_id", "uuid", "NO", "NO"),
                new ColumnState("currency", "character varying", "NO", "NO"),
                new ColumnState("category_id", "character varying", "NO", "NO"),
                new ColumnState("day", "date", "NO", "NO"),
                new ColumnState("deleted", "boolean", "NO", "NO"),
                new ColumnState("updated_at", "bigint", "NO", "NO"),
                new ColumnState("client_updated_at", "bigint", "YES", "NO")
        );
        assertThat(readUserColumns(databaseName)).containsExactly(
                new ColumnState("id", "bigint", "NO", "YES"),
                new ColumnState("email", "character varying", "NO", "NO"),
                new ColumnState("password", "character varying", "NO", "NO"),
                new ColumnState("role", "character varying", "NO", "NO"),
                new ColumnState("weekly_budget_amount", "numeric", "YES", "NO"),
                new ColumnState("sub", "uuid", "YES", "NO")
        );
        assertThat(readColumns(databaseName, "password_reset_token")).containsExactly(
                new ColumnState("id", "bigint", "NO", "YES"),
                new ColumnState("user_id", "bigint", "NO", "NO"),
                new ColumnState("token_hash", "character varying", "NO", "NO"),
                new ColumnState("expires_at", "timestamp with time zone", "NO", "NO"),
                new ColumnState("used_at", "timestamp with time zone", "YES", "NO"),
                new ColumnState("created_at", "timestamp with time zone", "NO", "NO")
        );
        assertThat(readColumns(databaseName, "user_category")).containsExactly(
                new ColumnState("owner_id", "bigint", "NO", "NO"),
                new ColumnState("id", "character varying", "NO", "NO"),
                new ColumnState("name", "character varying", "NO", "NO"),
                new ColumnState("deleted", "boolean", "NO", "NO"),
                new ColumnState("updated_at", "bigint", "NO", "NO")
        );
        assertThat(readColumns(databaseName, "expense_change_log")).containsExactly(
                new ColumnState("id", "bigint", "NO", "YES"),
                new ColumnState("owner_id", "bigint", "NO", "NO"),
                new ColumnState("expense_id", "uuid", "NO", "NO"),
                new ColumnState("outcome", "character varying", "NO", "NO"),
                new ColumnState("description", "character varying", "YES", "NO"),
                new ColumnState("amount", "bigint", "NO", "NO"),
                new ColumnState("currency", "character varying", "NO", "NO"),
                new ColumnState("category_id", "character varying", "NO", "NO"),
                new ColumnState("day", "date", "NO", "NO"),
                new ColumnState("deleted", "boolean", "NO", "NO"),
                new ColumnState("updated_at", "bigint", "NO", "NO"),
                new ColumnState("logged_at", "timestamp with time zone", "NO", "NO")
        );
        assertThat(readColumns(databaseName, "user_subscription")).containsExactly(
                new ColumnState("owner_id", "bigint", "NO", "NO"),
                new ColumnState("id", "uuid", "NO", "NO"),
                new ColumnState("name", "character varying", "NO", "NO"),
                new ColumnState("service", "character varying", "NO", "NO"),
                new ColumnState("account", "character varying", "NO", "NO"),
                new ColumnState("note", "character varying", "NO", "NO"),
                new ColumnState("plans", "jsonb", "NO", "NO"),
                new ColumnState("created", "date", "NO", "NO"),
                new ColumnState("ended", "boolean", "NO", "NO"),
                new ColumnState("deleted", "boolean", "NO", "NO"),
                new ColumnState("updated_at", "bigint", "NO", "NO")
        );
    }

    @Test
    void should_failStartup_when_schemaHistoryDivergesFromMigrationFiles() throws SQLException {
        String databaseName = createDatabase();

        try (ConfigurableApplicationContext ignored = startBudgetingApplication(databaseName)) {
            assertThat(readAppliedVersions(databaseName)).containsExactly("1", "2", "3", "4", "5", "6", "7", "8", "9", "10");
        }

        assertThatThrownBy(() -> startBudgetingApplication(
                databaseName,
                "spring.flyway.locations=classpath:db/test-migration/divergent"
        ))
                .rootCause()
                .hasMessageContaining("Validate failed")
                .hasMessageContaining("checksum");
    }

    @Test
    void should_notImplicitlyAlterSchema_when_entityAddsFieldWithoutMigration() throws SQLException {
        String databaseName = createDatabase();

        try (ConfigurableApplicationContext ignored = startBudgetingApplication(databaseName)) {
            assertThat(readAppliedVersions(databaseName)).containsExactly("1", "2", "3", "4", "5", "6", "7", "8", "9", "10");
        }

        assertThatThrownBy(() -> startSchemaValidationApplication(databaseName))
                .rootCause()
                .hasMessageContaining("missing column [notes]");

        assertThat(readColumnNames(databaseName)).doesNotContain("notes");
    }

    @Test
    void should_enableRowLevelSecurityOnAllPublicTables_when_migratingFromEmptyDatabase() throws SQLException {
        String databaseName = createDatabase();

        try (ConfigurableApplicationContext context = startBudgetingApplication(databaseName)) {
            assertThat(context.isActive()).isTrue();
        }

        assertThat(readAppliedVersions(databaseName)).containsExactly("1", "2", "3", "4", "5", "6", "7", "8", "9", "10");
        List<TableRlsState> tables = readPublicTableRlsStates(databaseName);
        assertThat(tables).isNotEmpty();
        assertThat(tables).extracting(TableRlsState::name).contains("flyway_schema_history", "user_category", "expense_change_log", "user_subscription");
        assertThat(tables).allSatisfy(table -> {
            assertThat(table.rlsEnabled())
                    .as("RLS enabled on public.%s", table.name())
                    .isTrue();
            assertThat(table.rlsForced())
                    .as("RLS not forced on public.%s", table.name())
                    .isFalse();
        });
        assertThat(countPublicPolicies(databaseName)).isZero();
    }

    @Test
    void should_enableRowLevelSecurityOnAllPublicTables_when_migratingFromV6WithExistingData() throws SQLException {
        String databaseName = createDatabase();

        Flyway.configure()
                .dataSource(databaseUrl(databaseName), POSTGRESQL.getUsername(), POSTGRESQL.getPassword())
                .locations("classpath:db/migration")
                .target("6")
                .load()
                .migrate();

        try (Connection connection = openOwnerConnection(databaseName);
             Statement statement = connection.createStatement()) {
            statement.execute("ALTER TABLE public.flyway_schema_history DISABLE ROW LEVEL SECURITY");
        }

        seedSampleData(databaseName);

        try (ConfigurableApplicationContext context = startBudgetingApplication(databaseName)) {
            assertThat(context.isActive()).isTrue();
        }

        assertThat(readAppliedVersions(databaseName)).containsExactly("1", "2", "3", "4", "5", "6", "7", "8", "9", "10");
        List<TableRlsState> tables = readPublicTableRlsStates(databaseName);
        assertThat(tables).isNotEmpty();
        assertThat(tables).extracting(TableRlsState::name).contains("flyway_schema_history", "user_category", "expense_change_log", "user_subscription");
        assertThat(tables).allSatisfy(table -> {
            assertThat(table.rlsEnabled())
                    .as("RLS enabled on public.%s", table.name())
                    .isTrue();
            assertThat(table.rlsForced())
                    .as("RLS not forced on public.%s", table.name())
                    .isFalse();
        });

        try (Connection connection = openOwnerConnection(databaseName)) {
            assertThat(countRows(connection, "app_user")).isEqualTo(1);
            assertThat(countRows(connection, "transaction_entity")).isEqualTo(1);
            assertThat(countRows(connection, "password_reset_token")).isEqualTo(1);
            assertThat(readSeededCategories(connection)).containsExactlyInAnyOrder(
                    new SeededCategory("comida", "Comida", false, 0L),
                    new SeededCategory("supermercado", "Supermercado", false, 0L),
                    new SeededCategory("farmacia", "Farmacia", false, 0L),
                    new SeededCategory("ropa", "Ropa", false, 0L),
                    new SeededCategory("transporte", "Transporte", false, 0L),
                    new SeededCategory("vivienda", "Vivienda", false, 0L),
                    new SeededCategory("hogar", "Hogar", false, 0L),
                    new SeededCategory("servicios", "Servicios", false, 0L),
                    new SeededCategory("entretenimiento", "Entretenimiento", false, 0L),
                    new SeededCategory("educacion", "Educación", false, 0L),
                    new SeededCategory("salud", "Salud", false, 0L),
                    new SeededCategory("cuidado-personal", "Cuidado personal", false, 0L),
                    new SeededCategory("mascotas", "Mascotas", false, 0L),
                    new SeededCategory("suscripciones", "Suscripciones", false, 0L),
                    new SeededCategory("regalos", "Regalos", false, 0L),
                    new SeededCategory("impuestos", "Impuestos", false, 0L),
                    new SeededCategory("deudas", "Deudas", false, 0L),
                    new SeededCategory("otros", "Otros", false, 0L)
            );
        }
    }

    @Test
    void should_denyReadAndInsertToNonOwnerWithFullGrants_when_rowLevelSecurityEnabled() throws SQLException {
        String databaseName = createDatabase();
        String roleName = "rls_user_" + UUID.randomUUID().toString().replace("-", "");
        String rolePassword = "rls_password";

        try (ConfigurableApplicationContext context = startBudgetingApplication(databaseName)) {
            assertThat(context.isActive()).isTrue();
        }

        seedSampleData(databaseName);

        try (Connection ownerConnection = openOwnerConnection(databaseName);
             Statement statement = ownerConnection.createStatement()) {
            statement.execute("CREATE ROLE \"" + roleName + "\" LOGIN PASSWORD '" + rolePassword + "' NOBYPASSRLS");
            statement.execute("GRANT USAGE ON SCHEMA public TO \"" + roleName + "\"");
            statement.execute("GRANT ALL PRIVILEGES ON ALL TABLES IN SCHEMA public TO \"" + roleName + "\"");
            statement.execute("GRANT ALL PRIVILEGES ON ALL SEQUENCES IN SCHEMA public TO \"" + roleName + "\"");
        }

        try {
            List<TableRlsState> tables = readPublicTableRlsStates(databaseName);

            try (Connection restrictedConnection = DriverManager.getConnection(
                    databaseUrl(databaseName), roleName, rolePassword)) {
                for (TableRlsState table : tables) {
                    assertThat(countRows(restrictedConnection, table.name()))
                            .as("Non-owner cannot read rows from public.%s", table.name())
                            .isZero();
                }

                assertRlsDeniedInsert(restrictedConnection,
                        "INSERT INTO app_user (email, password, role) VALUES ('blocked@example.com', 'hash', 'USER')");
                assertRlsDeniedInsert(restrictedConnection,
                        "INSERT INTO transaction_entity (description, amount, category, occurred_at) VALUES ('Blocked', 100, 'OTROS', NOW())");
                assertRlsDeniedInsert(restrictedConnection,
                        "INSERT INTO password_reset_token (user_id, token_hash, expires_at, created_at) VALUES (1, 'blocked-hash', NOW(), NOW())");
                assertRlsDeniedInsert(restrictedConnection,
                        "INSERT INTO user_category (owner_id, id, name, deleted, updated_at) VALUES (1, 'custom', 'Custom', false, 0)");
                assertRlsDeniedInsert(restrictedConnection,
                        "INSERT INTO expense_change_log (owner_id, expense_id, outcome, description, amount, currency, category_id, day, deleted, updated_at) VALUES (1, gen_random_uuid(), 'discarded', 'Blocked', 100, 'ARS', 'otros', DATE '2026-03-15', false, 1)");
                assertRlsDeniedInsert(restrictedConnection,
                        "INSERT INTO user_subscription (owner_id, id, name, service, account, note, plans, created, ended, deleted, updated_at) VALUES (1, gen_random_uuid(), 'Blocked', '', '', '', '[]'::jsonb, DATE '2026-03-15', false, false, 1)");
                assertRlsDeniedInsert(restrictedConnection,
                        "INSERT INTO flyway_schema_history (installed_rank, version, description, type, script, installed_by, execution_time, success) VALUES (999, '999', 'blocked', 'SQL', 'V999__blocked.sql', 'rls', 1, true)");
            }
        } finally {
            try (Connection ownerConnection = openOwnerConnection(databaseName);
                 Statement statement = ownerConnection.createStatement()) {
                statement.execute("REVOKE ALL PRIVILEGES ON ALL SEQUENCES IN SCHEMA public FROM \"" + roleName + "\"");
                statement.execute("REVOKE ALL PRIVILEGES ON ALL TABLES IN SCHEMA public FROM \"" + roleName + "\"");
                statement.execute("REVOKE USAGE ON SCHEMA public FROM \"" + roleName + "\"");
                statement.execute("DROP ROLE IF EXISTS \"" + roleName + "\"");
            }
        }
    }

    @Test
    void should_migrateFromV8WithExistingExpenses_andBackfillUuidBuenosAiresDayCurrencyAndCategory() throws SQLException {
        String databaseName = createDatabase();

        Flyway.configure()
                .dataSource(databaseUrl(databaseName), POSTGRESQL.getUsername(), POSTGRESQL.getPassword())
                .locations("classpath:db/migration")
                .target("8")
                .load()
                .migrate();

        long midnightDiffId;
        long cuidadoPersonalId;
        long nullCategoryId;
        long futureDatedId;
        long beforeMigrationMs;
        try (Connection connection = openOwnerConnection(databaseName);
             Statement statement = connection.createStatement()) {
            statement.execute("""
                    INSERT INTO app_user (email, password, role)
                    VALUES ('legacy@example.com', 'encoded-password', 'USER')
                    """);
            try (ResultSet rs = statement.executeQuery("""
                    INSERT INTO transaction_entity (description, amount, category, owner_id, occurred_at)
                    SELECT 'Late night pizza', 4500, 'COMIDA', id, TIMESTAMPTZ '2026-03-15 01:30:00+00'
                    FROM app_user WHERE email = 'legacy@example.com'
                    RETURNING id
                    """)) {
                rs.next();
                midnightDiffId = rs.getLong(1);
            }
            try (ResultSet rs = statement.executeQuery("""
                    INSERT INTO transaction_entity (description, amount, category, owner_id, occurred_at)
                    SELECT 'Shampoo', 3200, 'CUIDADO_PERSONAL', id, TIMESTAMPTZ '2026-03-15 15:00:00+00'
                    FROM app_user WHERE email = 'legacy@example.com'
                    RETURNING id
                    """)) {
                rs.next();
                cuidadoPersonalId = rs.getLong(1);
            }
            try (ResultSet rs = statement.executeQuery("""
                    INSERT INTO transaction_entity (description, amount, category, owner_id, occurred_at)
                    SELECT 'Uncategorized', 1000, NULL, id, TIMESTAMPTZ '2026-03-15 18:00:00+00'
                    FROM app_user WHERE email = 'legacy@example.com'
                    RETURNING id
                    """)) {
                rs.next();
                nullCategoryId = rs.getLong(1);
            }
            try (ResultSet rs = statement.executeQuery("""
                    INSERT INTO transaction_entity (description, amount, category, owner_id, occurred_at)
                    SELECT 'Future flight', 95000, 'TRANSPORTE', id, TIMESTAMPTZ '2099-05-10 15:00:00+00'
                    FROM app_user WHERE email = 'legacy@example.com'
                    RETURNING id
                    """)) {
                rs.next();
                futureDatedId = rs.getLong(1);
            }
            try (ResultSet rs = statement.executeQuery("SELECT FLOOR(EXTRACT(EPOCH FROM CURRENT_TIMESTAMP) * 1000)::bigint")) {
                rs.next();
                beforeMigrationMs = rs.getLong(1);
            }
        }

        try (ConfigurableApplicationContext context = startBudgetingApplication(databaseName)) {
            assertThat(context.isActive()).isTrue();
        }

        assertThat(readAppliedVersions(databaseName)).containsExactly("1", "2", "3", "4", "5", "6", "7", "8", "9", "10");

        long afterMigrationMs;
        try (Connection connection = openOwnerConnection(databaseName);
             Statement statement = connection.createStatement()) {
            try (ResultSet rs = statement.executeQuery("SELECT FLOOR(EXTRACT(EPOCH FROM CURRENT_TIMESTAMP) * 1000)::bigint")) {
                rs.next();
                afterMigrationMs = rs.getLong(1);
            }
            try (ResultSet rs = statement.executeQuery("""
                     SELECT id, external_id, currency, category_id, day, deleted, updated_at, occurred_at
                     FROM public.transaction_entity
                     ORDER BY id
                     """)) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getLong("id")).isEqualTo(midnightDiffId);
                UUID firstUuid = rs.getObject("external_id", UUID.class);
                assertThat(firstUuid).isNotNull();
                assertThat(rs.getString("currency")).isEqualTo("ARS");
                assertThat(rs.getString("category_id")).isEqualTo("comida");
                assertThat(rs.getString("day")).isEqualTo("2026-03-14");
                assertThat(rs.getBoolean("deleted")).isFalse();
                assertThat(rs.getLong("updated_at")).isGreaterThan(0L);

                assertThat(rs.next()).isTrue();
                assertThat(rs.getLong("id")).isEqualTo(cuidadoPersonalId);
                UUID secondUuid = rs.getObject("external_id", UUID.class);
                assertThat(secondUuid).isNotNull().isNotEqualTo(firstUuid);
                assertThat(rs.getString("currency")).isEqualTo("ARS");
                assertThat(rs.getString("category_id")).isEqualTo("cuidado-personal");
                assertThat(rs.getString("day")).isEqualTo("2026-03-15");
                assertThat(rs.getBoolean("deleted")).isFalse();
                assertThat(rs.getLong("updated_at")).isGreaterThan(0L);

                assertThat(rs.next()).isTrue();
                assertThat(rs.getLong("id")).isEqualTo(nullCategoryId);
                UUID thirdUuid = rs.getObject("external_id", UUID.class);
                assertThat(thirdUuid).isNotNull().isNotEqualTo(firstUuid).isNotEqualTo(secondUuid);
                assertThat(rs.getString("currency")).isEqualTo("ARS");
                assertThat(rs.getString("category_id")).isEqualTo("otros");
                assertThat(rs.getString("day")).isEqualTo("2026-03-15");
                assertThat(rs.getBoolean("deleted")).isFalse();
                assertThat(rs.getLong("updated_at")).isGreaterThan(0L);

                assertThat(rs.next()).isTrue();
                assertThat(rs.getLong("id")).isEqualTo(futureDatedId);
                UUID fourthUuid = rs.getObject("external_id", UUID.class);
                assertThat(fourthUuid).isNotNull().isNotEqualTo(firstUuid).isNotEqualTo(secondUuid).isNotEqualTo(thirdUuid);
                assertThat(rs.getString("currency")).isEqualTo("ARS");
                assertThat(rs.getString("category_id")).isEqualTo("transporte");
                assertThat(rs.getString("day")).isEqualTo("2099-05-10");
                assertThat(rs.getObject("occurred_at", Timestamp.class).toInstant())
                        .isEqualTo(Instant.parse("2099-05-10T15:00:00Z"));
                assertThat(rs.getBoolean("deleted")).isFalse();
                assertThat(rs.getLong("updated_at")).isBetween(beforeMigrationMs, afterMigrationMs);

                assertThat(rs.next()).isFalse();
            }
        }
    }

    private static ConfigurableApplicationContext startBudgetingApplication(String databaseName, String... extraProperties) {
        List<String> properties = baseProperties(databaseName);
        properties.addAll(List.of(extraProperties));

        return new SpringApplicationBuilder(BudgetingApplication.class)
                .web(WebApplicationType.NONE)
                .run(properties.stream().map(property -> "--" + property).toArray(String[]::new));
    }

    private static ConfigurableApplicationContext startSchemaValidationApplication(String databaseName) {
        List<String> properties = baseProperties(databaseName);
        properties.add("spring.flyway.enabled=false");
        properties.add("spring.jpa.hibernate.ddl-auto=validate");

        return new SpringApplicationBuilder(SchemaValidationApplication.class)
                .web(WebApplicationType.NONE)
                .run(properties.stream().map(property -> "--" + property).toArray(String[]::new));
    }

    private static List<String> baseProperties(String databaseName) {
        return new ArrayList<>(List.of(
                "spring.datasource.url=" + databaseUrl(databaseName),
                "spring.datasource.username=" + POSTGRESQL.getUsername(),
                "spring.datasource.password=" + POSTGRESQL.getPassword(),
                "spring.datasource.driver-class-name=org.postgresql.Driver",
                "spring.ai.openai.api-key=test-key",
                "spring.docker.compose.enabled=false",
                "spring.main.banner-mode=off"
        ));
    }

    private static String createDatabase() throws SQLException {
        String databaseName = "budgeting_" + UUID.randomUUID().toString().replace("-", "");

        try (var connection = DriverManager.getConnection(
                POSTGRESQL.getJdbcUrl(),
                POSTGRESQL.getUsername(),
                POSTGRESQL.getPassword());
             Statement statement = connection.createStatement()) {
            statement.execute("CREATE DATABASE \"" + databaseName + "\"");
        }

        return databaseName;
    }

    private static String databaseUrl(String databaseName) {
        return "jdbc:postgresql://%s:%d/%s".formatted(
                POSTGRESQL.getHost(),
                POSTGRESQL.getMappedPort(PostgreSQLContainer.POSTGRESQL_PORT),
                databaseName
        );
    }

    private static List<String> readAppliedVersions(String databaseName) throws SQLException {
        List<String> versions = new ArrayList<>();

        try (var connection = DriverManager.getConnection(databaseUrl(databaseName), POSTGRESQL.getUsername(), POSTGRESQL.getPassword());
             Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery("SELECT version FROM flyway_schema_history WHERE success = true ORDER BY installed_rank")) {
            while (resultSet.next()) {
                versions.add(resultSet.getString("version"));
            }
        }

        return versions;
    }

    private static List<ColumnState> readColumns(String databaseName) throws SQLException {
        List<ColumnState> columns = new ArrayList<>();
        String query = """
                SELECT column_name, data_type, is_nullable, is_identity
                FROM information_schema.columns
                WHERE table_schema = 'public' AND table_name = 'transaction_entity'
                ORDER BY ordinal_position
                """;

        try (var connection = DriverManager.getConnection(databaseUrl(databaseName), POSTGRESQL.getUsername(), POSTGRESQL.getPassword());
             Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery(query)) {
            while (resultSet.next()) {
                columns.add(new ColumnState(
                        resultSet.getString("column_name"),
                        resultSet.getString("data_type"),
                        resultSet.getString("is_nullable"),
                        resultSet.getString("is_identity")
                ));
            }
        }

        return columns;
    }

    private static List<ColumnState> readUserColumns(String databaseName) throws SQLException {
        return readColumns(databaseName, "app_user");
    }

    private static List<ColumnState> readColumns(String databaseName, String tableName) throws SQLException {
        List<ColumnState> columns = new ArrayList<>();
        String query = """
                SELECT column_name, data_type, is_nullable, is_identity
                FROM information_schema.columns
                WHERE table_schema = 'public' AND table_name = '%s'
                ORDER BY ordinal_position
                """.formatted(tableName);

        try (var connection = DriverManager.getConnection(databaseUrl(databaseName), POSTGRESQL.getUsername(), POSTGRESQL.getPassword());
             Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery(query)) {
            while (resultSet.next()) {
                columns.add(new ColumnState(
                        resultSet.getString("column_name"),
                        resultSet.getString("data_type"),
                        resultSet.getString("is_nullable"),
                        resultSet.getString("is_identity")
                ));
            }
        }

        return columns;
    }

    private static List<String> readColumnNames(String databaseName) throws SQLException {
        return readColumns(databaseName).stream()
                .map(ColumnState::name)
                .toList();
    }

    private static Connection openOwnerConnection(String databaseName) throws SQLException {
        return DriverManager.getConnection(databaseUrl(databaseName), POSTGRESQL.getUsername(), POSTGRESQL.getPassword());
    }

    private static void seedSampleData(String databaseName) throws SQLException {
        try (Connection connection = openOwnerConnection(databaseName);
             Statement statement = connection.createStatement()) {
            statement.execute("""
                    INSERT INTO app_user (email, password, role)
                    VALUES ('owner@example.com', 'encoded-password', 'USER')
                    """);
            statement.execute("""
                    INSERT INTO transaction_entity (description, amount, category, owner_id, occurred_at)
                    SELECT 'Coffee', 2500, 'COMIDA', id, NOW()
                    FROM app_user
                    WHERE email = 'owner@example.com'
                    """);
            statement.execute("""
                    INSERT INTO password_reset_token (user_id, token_hash, expires_at, created_at)
                    SELECT id, 'seed-token-hash', NOW() + INTERVAL '30 minutes', NOW()
                    FROM app_user
                    WHERE email = 'owner@example.com'
                    """);
        }
    }

    private static List<TableRlsState> readPublicTableRlsStates(String databaseName) throws SQLException {
        List<TableRlsState> states = new ArrayList<>();
        String query = """
                SELECT c.relname, c.relrowsecurity, c.relforcerowsecurity
                FROM pg_class c
                JOIN pg_namespace n ON n.oid = c.relnamespace
                WHERE n.nspname = 'public'
                  AND c.relkind IN ('r', 'p')
                ORDER BY c.relname
                """;

        try (Connection connection = openOwnerConnection(databaseName);
             Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery(query)) {
            while (resultSet.next()) {
                states.add(new TableRlsState(
                        resultSet.getString("relname"),
                        resultSet.getBoolean("relrowsecurity"),
                        resultSet.getBoolean("relforcerowsecurity")
                ));
            }
        }

        return states;
    }

    private static int countPublicPolicies(String databaseName) throws SQLException {
        try (Connection connection = openOwnerConnection(databaseName);
             Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery(
                     "SELECT count(*) FROM pg_policies WHERE schemaname = 'public'")) {
            resultSet.next();
            return resultSet.getInt(1);
        }
    }

    private static int countRows(Connection connection, String tableName) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery("SELECT count(*) FROM public.\"" + tableName + "\"")) {
            resultSet.next();
            return resultSet.getInt(1);
        }
    }

    private static void assertRlsDeniedInsert(Connection connection, String insertSql) {
        assertThatThrownBy(() -> {
            try (Statement statement = connection.createStatement()) {
                statement.executeUpdate(insertSql);
            }
        })
                .isInstanceOf(SQLException.class)
                .satisfies(error -> {
                    SQLException sqlException = (SQLException) error;
                    assertThat(sqlException.getSQLState()).isEqualTo("42501");
                    assertThat(sqlException.getMessage()).containsIgnoringCase("row-level security policy");
                });
    }

    private static List<SeededCategory> readSeededCategories(Connection connection) throws SQLException {
        List<SeededCategory> categories = new ArrayList<>();
        String query = "SELECT id, name, deleted, updated_at FROM public.user_category ORDER BY id";

        try (Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery(query)) {
            while (resultSet.next()) {
                categories.add(new SeededCategory(
                        resultSet.getString("id"),
                        resultSet.getString("name"),
                        resultSet.getBoolean("deleted"),
                        resultSet.getLong("updated_at")
                ));
            }
        }

        return categories;
    }

    private record SeededCategory(String id, String name, boolean deleted, long updatedAt) {
    }

    private record TableRlsState(String name, boolean rlsEnabled, boolean rlsForced) {
    }

    private record ColumnState(String name, String dataType, String nullable, String identity) {
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @EntityScan(basePackageClasses = migrationtest.EvolvedTransactionEntity.class)
    static class SchemaValidationApplication {
    }
}
