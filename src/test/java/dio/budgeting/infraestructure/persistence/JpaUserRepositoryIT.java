package dio.budgeting.infraestructure.persistence;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.core.read.ListAppender;
import dio.budgeting.BudgetingApplication;
import dio.budgeting.domain.user.User;
import dio.budgeting.domain.user.UserAlreadyExistsException;
import dio.budgeting.domain.user.UserRepository;
import dio.budgeting.domain.user.UserRole;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.slf4j.LoggerFactory;
import org.springframework.ai.audio.transcription.TranscriptionModel;
import org.springframework.ai.audio.tts.TextToSpeechModel;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(classes = BudgetingApplication.class, webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "spring.ai.openai.api-key=test-key",
        "spring.docker.compose.enabled=false"
})
@Testcontainers
class JpaUserRepositoryIT {

    @Container
    private static final PostgreSQLContainer<?> POSTGRESQL = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("budgeting")
            .withUsername("app")
            .withPassword("app");

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRESQL::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRESQL::getUsername);
        registry.add("spring.datasource.password", POSTGRESQL::getPassword);
    }

    @MockitoBean(answers = Answers.RETURNS_DEEP_STUBS)
    private ChatClient.Builder chatClientBuilder;

    @MockitoBean
    private OpenAiChatModel openAiChatModel;

    @MockitoBean
    private TranscriptionModel transcriptionModel;

    @MockitoBean
    private TextToSpeechModel textToSpeechModel;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void cleanDatabase() {
        jdbcTemplate.execute("TRUNCATE TABLE password_reset_token, user_category, transaction_entity, app_user RESTART IDENTITY CASCADE");
    }

    @Test
    void shouldTranslateDuplicateEmailViolationToUserAlreadyExistsWithoutLoggingEmail() {
        String email = "pii-email-conflict@example.com";
        UUID firstSub = UUID.randomUUID();
        UUID secondSub = UUID.randomUUID();
        userRepository.save(new User(null, email, "encoded-pass", UserRole.USER, null, firstSub));

        ListAppender<ILoggingEvent> appender = attachRootAppender();
        try {
            assertThatThrownBy(() -> userRepository.save(
                    new User(null, email, "encoded-pass", UserRole.USER, null, secondSub)))
                    .isInstanceOf(UserAlreadyExistsException.class);

            assertNoLogContains(appender.list, email);
            assertNoLogContains(appender.list, secondSub.toString());
        } finally {
            detachRootAppender(appender);
        }
    }

    @Test
    void shouldTranslateDuplicateSubViolationToUserAlreadyExistsWithoutLoggingSub() {
        UUID sharedSub = UUID.randomUUID();
        String firstEmail = "first-sub-owner@example.com";
        String secondEmail = "second-sub-owner@example.com";
        userRepository.save(new User(null, firstEmail, "encoded-pass", UserRole.USER, null, sharedSub));

        ListAppender<ILoggingEvent> appender = attachRootAppender();
        try {
            assertThatThrownBy(() -> userRepository.save(
                    new User(null, secondEmail, "encoded-pass", UserRole.USER, null, sharedSub)))
                    .isInstanceOf(UserAlreadyExistsException.class);

            assertNoLogContains(appender.list, sharedSub.toString());
            assertNoLogContains(appender.list, secondEmail);
        } finally {
            detachRootAppender(appender);
        }
    }

    @Test
    void shouldNotTranslateNonUniqueIntegrityViolationToUserAlreadyExists() {
        assertThatThrownBy(() -> userRepository.save(
                new User(null, "not-null-violation@example.com", null, UserRole.USER, null, UUID.randomUUID())))
                .isInstanceOf(DataIntegrityViolationException.class)
                .isNotInstanceOf(UserAlreadyExistsException.class);
    }

    private static ListAppender<ILoggingEvent> attachRootAppender() {
        Logger root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        root.addAppender(appender);
        return appender;
    }

    private static void detachRootAppender(ListAppender<ILoggingEvent> appender) {
        Logger root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        root.detachAppender(appender);
        appender.stop();
    }

    private static void assertNoLogContains(List<ILoggingEvent> events, String sensitiveValue) {
        for (ILoggingEvent event : events) {
            assertThat(event.getFormattedMessage())
                    .as("Log message from %s must not contain sensitive value", event.getLoggerName())
                    .doesNotContain(sensitiveValue);
            IThrowableProxy throwable = event.getThrowableProxy();
            while (throwable != null) {
                assertThat(throwable.getMessage())
                        .as("Throwable message from %s must not contain sensitive value", event.getLoggerName())
                        .doesNotContain(sensitiveValue);
                throwable = throwable.getCause();
            }
        }
    }
}
