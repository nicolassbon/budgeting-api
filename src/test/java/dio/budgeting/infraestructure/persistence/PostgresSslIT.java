package dio.budgeting.infraestructure.persistence;

import dio.budgeting.BudgetingApplication;

import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import javax.sql.DataSource;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class PostgresSslIT {

    private static final String ENABLE_SSL_INIT_SCRIPT = """
            #!/bin/sh
            set -eu
            cp /tmp/ssl/server.crt "$PGDATA/server.crt"
            cp /tmp/ssl/server.key "$PGDATA/server.key"
            chmod 600 "$PGDATA/server.key"
            cat >> "$PGDATA/postgresql.conf" <<'EOF'
            ssl = on
            ssl_cert_file = 'server.crt'
            ssl_key_file = 'server.key'
            EOF
            cat > "$PGDATA/pg_hba.conf" <<'EOF'
            local all all trust
            hostssl all all 0.0.0.0/0 scram-sha-256
            hostssl all all ::/0 scram-sha-256
            EOF
            """;

    private static final SslKeyPair SSL_KEY_PAIR = generateSelfSignedCertificate();

    @Container
    private static final PostgreSQLContainer<?> SSL_ONLY_POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("budgeting")
            .withUsername("app")
            .withPassword("app")
            .withCopyToContainer(Transferable.of(SSL_KEY_PAIR.certificate(), 0644), "/tmp/ssl/server.crt")
            .withCopyToContainer(Transferable.of(SSL_KEY_PAIR.privateKey(), 0644), "/tmp/ssl/server.key")
            .withCopyToContainer(Transferable.of(ENABLE_SSL_INIT_SCRIPT, 0755), "/docker-entrypoint-initdb.d/01-enable-ssl.sh");

    @Container
    private static final PostgreSQLContainer<?> NON_SSL_POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("budgeting")
            .withUsername("app")
            .withPassword("app");

    @Test
    void should_startAndMigrateWithEncryptedConnection_when_sslModeIsRequireAndServerAllowsOnlySsl() throws SQLException {
        String databaseName = createDatabase(SSL_ONLY_POSTGRES, "require");

        try (ConfigurableApplicationContext context = startBudgetingApplication(SSL_ONLY_POSTGRES, databaseName, "require")) {
            assertThat(context.isActive()).isTrue();

            DataSource dataSource = context.getBean(DataSource.class);
            try (Connection connection = dataSource.getConnection();
                 Statement statement = connection.createStatement()) {
                try (ResultSet resultSet = statement.executeQuery(
                        "SELECT ssl FROM pg_stat_ssl WHERE pid = pg_backend_pid()")) {
                    assertThat(resultSet.next()).isTrue();
                    assertThat(resultSet.getBoolean("ssl")).isTrue();
                }

                try (ResultSet versionsResult = statement.executeQuery(
                        "SELECT version FROM flyway_schema_history WHERE success = true ORDER BY installed_rank")) {
                    List<String> versions = new ArrayList<>();
                    while (versionsResult.next()) {
                        versions.add(versionsResult.getString("version"));
                    }
                    assertThat(versions).containsExactly("1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "11", "12", "13");
                }
            }
        }
    }

    @Test
    void should_refuseConnection_when_sslModeIsDisableAgainstSslOnlyServer() throws SQLException {
        String databaseName = createDatabase(SSL_ONLY_POSTGRES, "require");

        assertThatThrownBy(() -> startBudgetingApplication(SSL_ONLY_POSTGRES, databaseName, "disable"))
                .rootCause()
                .hasMessageContaining("pg_hba.conf");
    }

    @Test
    void should_failStartup_when_sslModeIsRequireAgainstNonSslServer() throws SQLException {
        String databaseName = createDatabase(NON_SSL_POSTGRES, "disable");

        assertThatThrownBy(() -> startBudgetingApplication(NON_SSL_POSTGRES, databaseName, "require"))
                .rootCause()
                .hasMessageContaining("does not support SSL");
    }

    private static ConfigurableApplicationContext startBudgetingApplication(
            PostgreSQLContainer<?> container,
            String databaseName,
            String sslMode) {
        List<String> properties = List.of(
                "POSTGRES_HOST=" + container.getHost(),
                "POSTGRES_PORT=" + container.getMappedPort(PostgreSQLContainer.POSTGRESQL_PORT),
                "POSTGRES_DB=" + databaseName,
                "POSTGRES_USER=" + container.getUsername(),
                "POSTGRES_PASSWORD=" + container.getPassword(),
                "POSTGRES_SSLMODE=" + sslMode,
                "spring.ai.openai.api-key=test-key",
                "spring.docker.compose.enabled=false",
                "spring.main.banner-mode=off"
        );

        return new SpringApplicationBuilder(BudgetingApplication.class)
                .web(WebApplicationType.NONE)
                .run(properties.stream().map(property -> "--" + property).toArray(String[]::new));
    }

    private static String createDatabase(PostgreSQLContainer<?> container, String sslMode) throws SQLException {
        String databaseName = "budgeting_ssl_" + UUID.randomUUID().toString().replace("-", "");
        String adminUrl = "jdbc:postgresql://%s:%d/%s?sslmode=%s".formatted(
                container.getHost(),
                container.getMappedPort(PostgreSQLContainer.POSTGRESQL_PORT),
                container.getDatabaseName(),
                sslMode
        );

        try (Connection connection = DriverManager.getConnection(
                adminUrl, container.getUsername(), container.getPassword());
             Statement statement = connection.createStatement()) {
            statement.execute("CREATE DATABASE \"" + databaseName + "\"");
        }

        return databaseName;
    }

    private static SslKeyPair generateSelfSignedCertificate() {
        Path tempDir = null;
        try {
            tempDir = Files.createTempDirectory("postgres-ssl-test-");
            Path certPath = tempDir.resolve("server.crt");
            Path keyPath = tempDir.resolve("server.key");

            Process process = new ProcessBuilder(
                    "openssl", "req", "-new", "-x509", "-days", "1", "-nodes",
                    "-subj", "/CN=localhost",
                    "-out", certPath.toString(),
                    "-keyout", keyPath.toString()
            )
                    .redirectErrorStream(true)
                    .start();

            String output = new String(process.getInputStream().readAllBytes());
            int exitCode = process.waitFor();
            if (exitCode != 0) {
                throw new IllegalStateException("openssl failed with exit code " + exitCode + ": " + output);
            }

            return new SslKeyPair(Files.readAllBytes(certPath), Files.readAllBytes(keyPath));
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            throw new IllegalStateException("Failed to generate self-signed certificate for Postgres SSL test", e);
        } finally {
            if (tempDir != null) {
                deleteDirectoryQuietly(tempDir);
            }
        }
    }

    private static void deleteDirectoryQuietly(Path directory) {
        try {
            Files.deleteIfExists(directory.resolve("server.crt"));
            Files.deleteIfExists(directory.resolve("server.key"));
            Files.deleteIfExists(directory);
        } catch (IOException ignored) {
            // Best-effort cleanup of temp scratch directory.
        }
    }

    private record SslKeyPair(byte[] certificate, byte[] privateKey) {
    }
}
