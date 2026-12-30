package dio.budgeting.config;

import dio.budgeting.application.DashboardService;
import dio.budgeting.application.TransactionService;
import dio.budgeting.application.auth.AuthService;
import dio.budgeting.application.auth.PasswordResetService;
import dio.budgeting.application.port.in.AuthUseCase;
import dio.budgeting.application.port.in.DashboardUseCase;
import dio.budgeting.application.port.in.PasswordResetUseCase;
import dio.budgeting.application.port.in.TransactionUseCase;
import dio.budgeting.application.port.in.V1AccountUseCase;
import dio.budgeting.application.port.in.V1ExpenseUseCase;
import dio.budgeting.application.port.in.V1SubscriptionUseCase;
import dio.budgeting.application.port.in.V1SyncUseCase;
import dio.budgeting.application.port.out.AuthenticatedUserProvider;
import dio.budgeting.application.port.out.PasswordHasher;
import dio.budgeting.application.port.out.PasswordResetMailSender;
import dio.budgeting.application.port.out.TransactionRunner;
import dio.budgeting.application.v1.V1AccountService;
import dio.budgeting.application.v1.V1ExpenseService;
import dio.budgeting.application.v1.V1RecordSyncService;
import dio.budgeting.application.v1.V1SubscriptionService;
import dio.budgeting.application.v1.V1SyncService;
import dio.budgeting.domain.TransactionRepository;
import dio.budgeting.domain.category.UserCategoryRepository;
import dio.budgeting.domain.expense.ExpenseChangeLogRepository;
import dio.budgeting.domain.subscription.UserSubscriptionRepository;
import dio.budgeting.domain.sync.RecordChangeLogRepository;
import dio.budgeting.domain.sync.SyncBatchRepository;
import dio.budgeting.domain.sync.SyncChangeRepository;
import dio.budgeting.domain.sync.SyncReadRepository;
import dio.budgeting.domain.user.PasswordResetTokenRepository;
import dio.budgeting.domain.user.UserRepository;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

@Configuration(proxyBeanMethods = false)
public class ApplicationConfig {

    @Bean
    TransactionUseCase transactionUseCase(TransactionRepository transactionRepository,
                                          AuthenticatedUserProvider authenticatedUserProvider,
                                          UserRepository userRepository,
                                          TransactionRunner transactionRunner,
                                          Clock clock) {
        return new TransactionService(
                transactionRepository,
                authenticatedUserProvider,
                userRepository,
                transactionRunner,
                clock
        );
    }

    @Bean
    DashboardUseCase dashboardUseCase(TransactionRepository transactionRepository,
                                      AuthenticatedUserProvider authenticatedUserProvider,
                                      Clock clock) {
        return new DashboardService(transactionRepository, authenticatedUserProvider, clock);
    }

    @Bean
    AuthUseCase authUseCase(UserRepository userRepository,
                            TransactionRunner transactionRunner) {
        return new AuthService(userRepository, transactionRunner);
    }

    @Bean
    PasswordResetUseCase passwordResetUseCase(UserRepository userRepository,
                                              PasswordResetTokenRepository tokenRepository,
                                              PasswordResetMailSender mailSender,
                                              PasswordHasher passwordHasher,
                                              PasswordResetConfigProperties properties,
                                              Clock clock,
                                              TransactionRunner transactionRunner) {
        return new PasswordResetService(
                userRepository,
                tokenRepository,
                mailSender,
                passwordHasher,
                properties.toSettings(),
                clock,
                transactionRunner
        );
    }

    @Bean
    V1AccountUseCase v1AccountUseCase(UserRepository userRepository,
                                      UserCategoryRepository userCategoryRepository,
                                      PasswordHasher passwordHasher,
                                      TransactionRunner transactionRunner) {
        return new V1AccountService(userRepository, userCategoryRepository, passwordHasher, transactionRunner);
    }

    @Bean
    V1ExpenseUseCase v1ExpenseUseCase(TransactionRepository transactionRepository,
                                      ExpenseChangeLogRepository expenseChangeLogRepository,
                                      UserRepository userRepository,
                                      TransactionRunner transactionRunner,
                                      Clock clock) {
        return new V1ExpenseService(
                transactionRepository,
                expenseChangeLogRepository,
                userRepository,
                transactionRunner,
                clock
        );
    }

    @Bean
    V1SubscriptionUseCase v1SubscriptionUseCase(UserSubscriptionRepository userSubscriptionRepository,
                                                TransactionRunner transactionRunner) {
        return new V1SubscriptionService(userSubscriptionRepository, transactionRunner);
    }

    @Bean
    V1RecordSyncService v1RecordSyncService(UserCategoryRepository userCategoryRepository,
                                            TransactionRepository transactionRepository,
                                            UserSubscriptionRepository userSubscriptionRepository,
                                            ExpenseChangeLogRepository expenseChangeLogRepository,
                                            RecordChangeLogRepository recordChangeLogRepository,
                                            Clock clock) {
        return new V1RecordSyncService(
                userCategoryRepository,
                transactionRepository,
                userSubscriptionRepository,
                expenseChangeLogRepository,
                recordChangeLogRepository,
                clock
        );
    }

    @Bean
    V1SyncUseCase v1SyncUseCase(UserRepository userRepository,
                                V1RecordSyncService recordSyncService,
                                SyncChangeRepository syncChangeRepository,
                                SyncReadRepository syncReadRepository,
                                SyncBatchRepository syncBatchRepository,
                                TransactionRunner transactionRunner) {
        return new V1SyncService(
                userRepository,
                recordSyncService,
                syncChangeRepository,
                syncReadRepository,
                syncBatchRepository,
                transactionRunner
        );
    }
}
