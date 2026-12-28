package dio.budgeting.domain.subscription;

public enum PlanInterval {
    MONTH,
    YEAR;

    public String wireValue() {
        return switch (this) {
            case MONTH -> "month";
            case YEAR -> "year";
        };
    }

    public static PlanInterval fromWireValue(String value) {
        if (value == null) {
            throw new IllegalArgumentException("Plan interval must not be null");
        }
        return switch (value) {
            case "month" -> MONTH;
            case "year" -> YEAR;
            default -> throw new IllegalArgumentException("Unknown plan interval: " + value);
        };
    }
}
