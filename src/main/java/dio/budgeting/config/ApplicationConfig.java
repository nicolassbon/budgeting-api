package dio.budgeting.config;

import dio.budgeting.application.DashboardService;
import dio.budgeting.application.TransactionService;
import dio.budgeting.application.auth.AuthService;
import dio.budgeting.application.auth.PasswordResetService;
import dio.budgeting.application.port.in.AuthUseCase;
import dio.budgeting.application.port.in.DashboardUseCase;
import dio.budgeting.application.port.in.PasswordResetUseCase;
import dio.budgeting.application.port.in.TransactionUseCase;
import dio.budgeting.application.port.out.AuthenticatedUserProvider;
import dio.budgeting.application.port.out.PasswordHasher;
import dio.budgeting.application.port.out.PasswordResetMailSender;
import dio.budgeting.application.port.out.TransactionRunner;
import dio.budgeting.domain.TransactionRepository;
import dio.budgeting.domain.user.PasswordResetTokenRepository;
import dio.budgeting.domain.user.UserRepository;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

@Configuration(proxyBeanMethods = false)
public class ApplicationConfig {

    @Bean
    TransactionUseCase transactionUseCase(TransactionRepository transactionRepository,
                                          AuthenticatedUserProvider authenticatedUserProvider) {
        return new TransactionService(transactionRepository, authenticatedUserProvider);
    }

    @Bean
    DashboardUseCase dashboardUseCase(TransactionRepository transactionRepository,
                                      AuthenticatedUserProvider authenticatedUserProvider,
                                      Clock clock) {
        return new DashboardService(transactionRepository, authenticatedUserProvider, clock);
    }

    @Bean
    AuthUseCase authUseCase(UserRepository userRepository,
                            PasswordHasher passwordHasher,
                            TransactionRunner transactionRunner) {
        return new AuthService(userRepository, passwordHasher, transactionRunner);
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
}
