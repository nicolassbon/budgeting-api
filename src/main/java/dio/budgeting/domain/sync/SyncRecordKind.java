package dio.budgeting.domain.sync;

public enum SyncRecordKind {
    CATEGORY("category"),
    EXPENSE("expense"),
    SUBSCRIPTION("subscription");

    private final String wireValue;

    SyncRecordKind(String wireValue) {
        this.wireValue = wireValue;
    }

    public String wireValue() {
        return wireValue;
    }

    public static SyncRecordKind fromWireValue(String raw) {
        if (raw == null) {
            return null;
        }
        return switch (raw) {
            case "category" -> CATEGORY;
            case "expense" -> EXPENSE;
            case "subscription" -> SUBSCRIPTION;
            default -> throw new IllegalArgumentException("Unknown sync record kind: " + raw);
        };
    }
}
