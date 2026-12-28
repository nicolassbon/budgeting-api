package dio.budgeting.domain.sync;

public final class RecordConflictResolver {

    private RecordConflictResolver() {
    }

    public static boolean incomingWins(
            boolean storedDeleted,
            boolean storedEnded,
            long storedUpdatedAt,
            boolean incomingDeleted,
            boolean incomingEnded,
            long incomingUpdatedAt
    ) {
        if (storedDeleted != incomingDeleted) {
            return incomingDeleted;
        }
        if (storedEnded != incomingEnded) {
            return incomingEnded;
        }
        return incomingUpdatedAt > storedUpdatedAt;
    }

    public static boolean incomingWins(
            boolean storedDeleted,
            long storedUpdatedAt,
            boolean incomingDeleted,
            long incomingUpdatedAt
    ) {
        return incomingWins(storedDeleted, false, storedUpdatedAt, incomingDeleted, false, incomingUpdatedAt);
    }
}
