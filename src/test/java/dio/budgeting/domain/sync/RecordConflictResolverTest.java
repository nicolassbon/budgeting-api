package dio.budgeting.domain.sync;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

class RecordConflictResolverTest {

    @ParameterizedTest(name = "stored(del={0},end={1},at={2}) vs incoming(del={3},end={4},at={5}) => {6}")
    @CsvSource({
            // deleted=true beats deleted=false regardless of updatedAt or ended
            "false, false, 200, true,  false, 100, true",
            "false, false, 200, true,  false, 200, true",
            "false, false, 200, true,  false, 300, true",
            "false, true,  200, true,  false, 100, true",
            "false, true,  200, true,  false, 200, true",
            "false, true,  200, true,  false, 300, true",

            // stored deleted=true beats incoming deleted=false regardless of updatedAt or ended
            "true,  false, 100, false, false, 200, false",
            "true,  false, 200, false, false, 200, false",
            "true,  false, 300, false, false, 100, false",
            "true,  false, 100, false, true,  200, false",
            "true,  false, 200, false, true,  200, false",
            "true,  false, 300, false, true,  100, false",

            // when deleted agrees (both false), ended=true beats ended=false regardless of updatedAt
            "false, false, 200, false, true,  100, true",
            "false, false, 200, false, true,  200, true",
            "false, false, 200, false, true,  300, true",
            "false, true,  100, false, false, 200, false",
            "false, true,  200, false, false, 200, false",
            "false, true,  300, false, false, 100, false",

            // when deleted agrees (both true), ended=true beats ended=false regardless of updatedAt
            "true,  false, 200, true,  true,  100, true",
            "true,  false, 200, true,  true,  200, true",
            "true,  false, 200, true,  true,  300, true",
            "true,  true,  100, true,  false, 200, false",
            "true,  true,  200, true,  false, 200, false",
            "true,  true,  300, true,  false, 100, false",

            // when both deleted and ended agree, strictly higher updatedAt wins; equal or lower loses
            "false, false, 100, false, false, 101, true",
            "false, false, 100, false, false, 100, false",
            "false, false, 100, false, false, 99,  false",
            "false, true,  100, false, true,  101, true",
            "false, true,  100, false, true,  100, false",
            "false, true,  100, false, true,  99,  false",
            "true,  false, 100, true,  false, 101, true",
            "true,  false, 100, true,  false, 100, false",
            "true,  false, 100, true,  false, 99,  false",
            "true,  true,  100, true,  true,  101, true",
            "true,  true,  100, true,  true,  100, false",
            "true,  true,  100, true,  true,  99,  false"
    })
    void shouldResolveConflictAccordingToPriorityTable(
            boolean storedDeleted,
            boolean storedEnded,
            long storedUpdatedAt,
            boolean incomingDeleted,
            boolean incomingEnded,
            long incomingUpdatedAt,
            boolean expectedIncomingWins
    ) {
        assertThat(RecordConflictResolver.incomingWins(
                storedDeleted,
                storedEnded,
                storedUpdatedAt,
                incomingDeleted,
                incomingEnded,
                incomingUpdatedAt
        )).isEqualTo(expectedIncomingWins);
    }

    @Test
    void shouldDelegateFourArgOverloadWithoutEnded() {
        assertThat(RecordConflictResolver.incomingWins(false, 200L, true, 100L)).isTrue();
        assertThat(RecordConflictResolver.incomingWins(true, 100L, false, 200L)).isFalse();
        assertThat(RecordConflictResolver.incomingWins(false, 100L, false, 101L)).isTrue();
        assertThat(RecordConflictResolver.incomingWins(false, 100L, false, 100L)).isFalse();
        assertThat(RecordConflictResolver.incomingWins(false, 100L, false, 99L)).isFalse();
    }
}
