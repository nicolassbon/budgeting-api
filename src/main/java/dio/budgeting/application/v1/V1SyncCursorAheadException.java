package dio.budgeting.application.v1;

public class V1SyncCursorAheadException extends RuntimeException {
    public V1SyncCursorAheadException() {
        super("Cursor is ahead of server revision");
    }
}
