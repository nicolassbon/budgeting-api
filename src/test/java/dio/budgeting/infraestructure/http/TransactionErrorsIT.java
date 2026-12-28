package dio.budgeting.infraestructure.http;

import dio.budgeting.BudgetingApplication;
import dio.budgeting.TestUsers;
import dio.budgeting.application.port.out.PasswordHasher;
import dio.budgeting.domain.user.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Runs against a real server because MockMvc does not perform the container's /error dispatch,
 * which is what writes the JSON body of the 400 and 404 responses.
 */
@SpringBootTest(classes = BudgetingApplication.class, webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "spring.ai.openai.api-key=test-key",
        "spring.docker.compose.enabled=false"
})
@Testcontainers
class TransactionErrorsIT {
    private static final String CSRF_TOKEN = UUID.randomUUID().toString();
    private static final String CSRF_COOKIE = "XSRF-TOKEN=" + CSRF_TOKEN;

    @Container
    private static final PostgreSQLContainer<?> POSTGRESQL = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("budgeting")
            .withUsername("app")
            .withPassword("app");

    @DynamicPropertySource
    static void configureDatabase(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRESQL::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRESQL::getUsername);
        registry.add("spring.datasource.password", POSTGRESQL::getPassword);
    }

    @Value("${local.server.port}")
    private int port;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordHasher passwordHasher;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void shouldReturnJsonErrorBodyWhenUpdatingMissingTransaction() throws Exception {
        TestUsers.create(userRepository, passwordHasher, "user@example.com", "secret123");
        try (HttpClient client = HttpClient.newHttpClient()) {
            String credentials = "{\"email\":\"user@example.com\",\"password\":\"secret123\"}";
            HttpResponse<String> login = send(client, "POST", "/auth/login", credentials, CSRF_COOKIE);
            assertThat(login.statusCode()).isEqualTo(200);

            HttpResponse<String> response = send(client, "PUT", "/transactions/99999",
                    "{\"description\":\"Missing\",\"amount\":100,\"category\":\"COMIDA\"}",
                    CSRF_COOKIE + "; " + sessionCookie(login));

            assertThat(response.statusCode()).isEqualTo(404);
            assertThat(response.headers().firstValue("Content-Type")).hasValue("application/json");
            assertThat(response.body())
                    .contains("\"status\":404")
                    .contains("\"error\":\"Not Found\"")
                    .contains("\"path\":\"/transactions/99999\"");
        }
    }

    @Test
    void shouldRejectAmountsOutsideTheV1ContractAndKeepTheStoredTransaction() throws Exception {
        TestUsers.create(userRepository, passwordHasher, "amounts@example.com", "secret123");
        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpResponse<String> login = send(client, "POST", "/auth/login",
                    "{\"email\":\"amounts@example.com\",\"password\":\"secret123\"}", CSRF_COOKIE);
            assertThat(login.statusCode()).isEqualTo(200);
            String cookies = CSRF_COOKIE + "; " + sessionCookie(login);

            HttpResponse<String> created = send(client, "POST", "/transactions", transactionWithAmount(99_999_999_900L), cookies);
            assertThat(created.statusCode()).isEqualTo(201);
            String id = created.body().replaceAll(".*\"id\":\"?(\\d+).*", "$1");
            HttpResponse<String> smallest = send(client, "PUT", "/transactions/" + id, transactionWithAmount(1), cookies);
            assertThat(smallest.statusCode()).isEqualTo(200);
            String stored = storedTransactions();

            for (long amount : new long[]{0, -500, 99_999_999_901L}) {
                for (HttpResponse<String> response : List.of(
                        send(client, "POST", "/transactions", transactionWithAmount(amount), cookies),
                        send(client, "PUT", "/transactions/" + id, transactionWithAmount(amount), cookies))) {
                    assertThat(response.statusCode()).isEqualTo(400);
                    assertThat(response.headers().firstValue("Content-Type")).hasValue("application/json");
                    assertThat(response.body()).contains("\"status\":400").contains("\"error\":\"Bad Request\"");
                }
            }

            assertThat(storedTransactions()).isEqualTo(stored);
        }
    }

    private String storedTransactions() {
        return jdbcTemplate.queryForList("SELECT * FROM transaction_entity ORDER BY id").toString();
    }

    private static String transactionWithAmount(long amount) {
        return "{\"description\":\"Lunch\",\"amount\":" + amount + ",\"category\":\"COMIDA\"}";
    }

    private HttpResponse<String> send(HttpClient client, String method, String path, String body, String cookies)
            throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .header("X-XSRF-TOKEN", CSRF_TOKEN)
                .header("Cookie", cookies)
                .method(method, HttpRequest.BodyPublishers.ofString(body))
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static String sessionCookie(HttpResponse<String> response) {
        return response.headers().allValues("Set-Cookie").stream()
                .map(cookie -> cookie.split(";", 2)[0])
                .filter(cookie -> cookie.startsWith("JSESSIONID="))
                .findFirst()
                .orElseThrow();
    }
}
