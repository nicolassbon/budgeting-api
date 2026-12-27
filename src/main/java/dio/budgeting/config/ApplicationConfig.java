package dio.budgeting.config;

import dio.budgeting.application.DashboardService;
import dio.budgeting.application.TransactionService;
import dio.budgeting.application.port.in.DashboardUseCase;
import dio.budgeting.application.port.in.TransactionUseCase;
import dio.budgeting.application.port.out.AuthenticatedUserProvider;
import dio.budgeting.domain.TransactionRepository;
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
}
