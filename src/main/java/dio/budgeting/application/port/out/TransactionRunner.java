package dio.budgeting.application.port.out;

import java.util.function.Supplier;

public interface TransactionRunner {
    <T> T execute(Supplier<T> action);

    default void executeVoid(Runnable action) {
        execute(() -> {
            action.run();
            return null;
        });
    }

    <T> T executeReadOnly(Supplier<T> action);
}
