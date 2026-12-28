package dio.budgeting.domain.sync;

public enum SyncChangeStatus {
    APPLIED("applied"),
    DISCARDED("discarded"),
    REJECTED("rejected");

    private final String wireValue;

    SyncChangeStatus(String wireValue) {
        this.wireValue = wireValue;
    }

    public String wireValue() {
        return wireValue;
    }

    public static SyncChangeStatus fromWireValue(String raw) {
        return switch (raw) {
            case "applied" -> APPLIED;
            case "discarded" -> DISCARDED;
            case "rejected" -> REJECTED;
            default -> throw new IllegalArgumentException("Unknown sync change status: " + raw);
        };
    }
}
