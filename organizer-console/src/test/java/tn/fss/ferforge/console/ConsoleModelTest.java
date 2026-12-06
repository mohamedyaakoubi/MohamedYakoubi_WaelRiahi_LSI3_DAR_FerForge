package tn.fss.ferforge.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tn.fss.ferforge.common.dto.CommandResult;
import tn.fss.ferforge.messaging.PresenceEvent;
import tn.fss.ferforge.ui.Tone;

/** F7 and F17: the organizer sees who is here, what each judge still owes, and whether it is live. */
class ConsoleModelTest {

    @Test
    void eachJudgeGetsOneLineWithPresenceAndProgress() {
        PresenceEvent presence = new PresenceEvent(List.of(new PresenceEvent.Judge("rev-2", true, 1),
                new PresenceEvent.Judge("judge-1", false, 42), new PresenceEvent.Judge("rev-1", false, -1)), Map.of());
        Map<String, String> progress = Map.of("rev-1", "0/3", "rev-2", "2/3", "judge-1", "4/4", "rev-9", "0/3");
        assertEquals(List.of(new ConsoleModel.JudgeLine("rev-2", "here", "2/3"),
                new ConsoleModel.JudgeLine("judge-1", "away, last seen 42 s ago", "4/4"),
                new ConsoleModel.JudgeLine("rev-1", "never seen", "0/3"),
                new ConsoleModel.JudgeLine("rev-9", "never seen", "0/3")), ConsoleModel.lines(presence, progress));
    }

    @Test
    void aJudgeWithoutProgressShowsADash() {
        PresenceEvent presence = new PresenceEvent(List.of(new PresenceEvent.Judge("rev-1", true, 0)), Map.of());
        assertEquals(List.of(new ConsoleModel.JudgeLine("rev-1", "here", "-")), ConsoleModel.lines(presence, Map.of()));
    }

    @Test
    void theHeaderSaysTheEventTheRoundAndTheCounts() {
        assertEquals("No event yet", ConsoleModel.header(Map.of("event", "")));
        assertEquals("Peer review: no round yet", ConsoleModel.header(Map.of("event", "Peer review", "round", "")));
        assertEquals("Peer review: round R2 open, 18:05 left; 6 evaluations, 10 missing", ConsoleModel.header(Map.of(
                "event", "Peer review", "round", "R2", "roundOpen", "true", "secondsLeft", "1085", "evaluations", "6", "missing", "10")));
        assertEquals("Peer review: round R1 closed; 7 evaluations, 0 missing", ConsoleModel.header(Map.of(
                "event", "Peer review", "round", "R1", "roundOpen", "false", "secondsLeft", "0", "evaluations", "7", "missing", "0")));
    }

    @Test
    void aRefusedStatusShowsTheRefusalNotAnEmptyEvent() {
        assertEquals("Refused: unknown organizer", ConsoleModel.header(CommandResult.refused("unknown organizer")));
        assertEquals("Peer review: no round yet",
                ConsoleModel.header(CommandResult.done("status", Map.of("event", "Peer review", "round", ""))));
    }

    @Test
    void aServerThatDoesNotAnswerIsSaidInPlainWords() {
        String plain = "The server does not answer; trying again every 10 s";
        assertEquals(plain, ConsoleModel.problem(new java.rmi.ConnectException("connection refused")));
        assertEquals(plain, ConsoleModel.problem(new javax.naming.ServiceUnavailableException()));
        assertEquals("Error: the codes file cannot be written", ConsoleModel.problem(new java.io.IOException("the codes file cannot be written")));
        assertEquals("Error: IllegalStateException", ConsoleModel.problem(new IllegalStateException()));
        assertTrue(ConsoleModel.isConnectionProblem(plain));
    }

    @Test
    void refusedHeartbeatsAreListedByReason() {
        assertEquals("", ConsoleModel.refused(Map.of()));
        assertEquals("Refused heartbeats: 2 bad signature, 1 unknown judge",
                ConsoleModel.refused(Map.of("unknown judge", 1L, "bad signature", 2L)));
    }

    @Test
    void theConsoleSaysWhetherItIsLive() {
        assertEquals("Live", ConsoleModel.connection(true, null));
        assertEquals("Connecting to the server", ConsoleModel.connection(false, null));
        assertEquals("Reconnecting since 14:05:10", ConsoleModel.connection(false, LocalTime.of(14, 5, 10)));
    }

    @Test
    void presenceAndLivenessGetATone() {
        assertEquals(Tone.OK, ConsoleModel.presenceTone("here"));
        assertEquals(Tone.WARN, ConsoleModel.presenceTone("away, last seen 42 s ago"));
        assertEquals(Tone.IDLE, ConsoleModel.presenceTone("never seen"));
        assertEquals(Tone.OK, ConsoleModel.connectionTone(ConsoleModel.connection(true, null)));
        assertEquals(Tone.WARN, ConsoleModel.connectionTone(ConsoleModel.connection(false, null)));
        assertEquals(Tone.WARN, ConsoleModel.connectionTone(ConsoleModel.connection(false, LocalTime.of(9, 0))));
    }
}
