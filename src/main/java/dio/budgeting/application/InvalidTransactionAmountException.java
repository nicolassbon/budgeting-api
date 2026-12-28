package dio.budgeting.application;

public class InvalidTransactionAmountException extends RuntimeException {
    public InvalidTransactionAmountException() {
        super("Transaction amount is out of range");
    }
}
