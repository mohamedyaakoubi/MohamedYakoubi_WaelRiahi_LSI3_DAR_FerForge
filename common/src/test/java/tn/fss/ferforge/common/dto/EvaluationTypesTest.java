package tn.fss.ferforge.common.dto;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

/** F3, F4 and F21: what the small value types of an evaluation promise to the apps and the server. */
class EvaluationTypesTest {

    /**
     * Threat model T7 and T10 (constraint 10): what a laptop sends carries no time of its own, so a
     * laptop's clock can never decide whether an evaluation or a check is on time.
     */
    @Test
    void nothingALaptopSendsCarriesATime() {
        for (Class<?> sent : new Class<?>[] {SignedScore.class, Feedback.class, CheckRequest.class, SignedCommand.class}) {
            for (java.lang.reflect.RecordComponent c : sent.getRecordComponents()) {
                String name = c.getName().toLowerCase(java.util.Locale.ROOT);
                assertFalse(name.contains("time") || name.contains("millis") || name.contains("date") || name.contains("clock")
                        || name.contains("nanos"), sent.getSimpleName() + "." + c.getName());
                assertFalse(c.getType().getName().startsWith("java.time"), sent.getSimpleName() + "." + c.getName());
            }
        }
    }

    @Test
    void noWordsAreEmptyTextsNotMissingOnes() {
        Feedback none = Feedback.none();
        assertEquals(Map.of(), none.comments());
        assertEquals("", none.works());
        assertEquals("", none.improve());
        assertEquals(Map.of(), none.bonus());
    }

    @Test
    void aCommandResultSaysWhetherItWorkedAndWhy() {
        CommandResult done = CommandResult.done("1 code issued", Map.of("judge-1", "CODE"));
        assertTrue(done.ok());
        assertEquals("1 code issued", done.message());
        assertEquals("CODE", done.data().get("judge-1"));
        CommandResult refused = CommandResult.refused("no event yet");
        assertFalse(refused.ok());
        assertEquals("no event yet", refused.message());
        assertEquals(Map.of(), refused.data());
    }

    @Test
    void theTotalOfAnEvaluationIsTheSumOfItsMarks() {
        SignedScore score = new SignedScore("s-1", "R1", "team-a", "judge-1", Map.of("a", 25, "b", 10), Feedback.none(),
                "nonce", new byte[64]);
        assertEquals(35, score.marksTotalTenths());
    }

    @Test
    void beforeAnyRoundTheViewIsEmptyButCarriesTheServerKey() {
        RoundView none = RoundView.none("server-key");
        assertEquals("", none.roundId());
        assertTrue(none.teams().isEmpty());
        assertFalse(none.open());
        assertEquals(0, none.remainingMillis());
        assertEquals("", none.nonce());
        assertEquals("server-key", none.serverPublicKey());
        assertNull(none.grid());
    }
}
