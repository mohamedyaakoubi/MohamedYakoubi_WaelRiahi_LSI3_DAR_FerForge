package tn.fss.ferforge.common.record;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** F10 and threat model T4, T43: one rule for the record's chain, used by the server, the audit and the restore. */
class RecordChainTest {

    private static List<String> chain(int length) {
        List<String> lines = new ArrayList<>();
        String prev = RecordChain.GENESIS;
        for (int i = 0; i < length; i++) {
            RecordChain.Link link = RecordChain.link(i, "score", Map.of("scoreId", "s-" + i, "marks", Map.of("idea", i)), 1_000L + i, prev);
            lines.add(RecordChain.line(link));
            prev = link.hash();
        }
        return lines;
    }

    @Test
    void aLineSurvivesItsTextAndItsFingerprintCoversEveryField() {
        RecordChain.Link link = RecordChain.link(0, "round-opened", Map.of("roundId", "R1"), 1_765_000_000_000L, RecordChain.GENESIS);
        assertEquals(link, RecordChain.parse(RecordChain.line(link)));
        assertEquals(64, link.hash().length());
        RecordChain.Link otherTime = RecordChain.link(0, "round-opened", Map.of("roundId", "R1"), 1_765_000_000_001L, RecordChain.GENESIS);
        RecordChain.Link otherPayload = RecordChain.link(0, "round-opened", Map.of("roundId", "R2"), 1_765_000_000_000L, RecordChain.GENESIS);
        assertEquals(3, java.util.Set.of(link.hash(), otherTime.hash(), otherPayload.hash()).size());
    }

    @Test
    void aWholeChainVerifiesAndGivesItsHead() {
        List<String> lines = chain(5);
        List<RecordChain.Link> links = RecordChain.verify(lines);
        assertEquals(5, links.size());
        assertEquals(RecordChain.parse(lines.get(4)).hash(), links.get(4).hash());
        assertEquals(List.of(), RecordChain.verify(List.of()));
    }

    @Test
    void theFirstChangedRecordIsNamed() {
        List<String> lines = chain(5);
        lines.set(2, lines.get(2).replace("\"idea\":2", "\"idea\":9"));
        assertEquals("record 2 does not match its fingerprint",
                assertThrows(IllegalStateException.class, () -> RecordChain.verify(lines)).getMessage());
    }

    @Test
    void aRemovedOrMovedRecordIsNamed() {
        List<String> lines = chain(5);
        lines.remove(1);
        assertEquals("record 1 does not follow record 0",
                assertThrows(IllegalStateException.class, () -> RecordChain.verify(lines)).getMessage());
        List<String> swapped = chain(3);
        String first = swapped.get(0);
        swapped.set(0, swapped.get(1));
        swapped.set(1, first);
        assertThrows(IllegalStateException.class, () -> RecordChain.verify(swapped));
    }

    @Test
    void blankLinesAreSkippedAndAnythingElseThatIsNotARecordIsRefused() {
        List<String> lines = new ArrayList<>(chain(2));
        lines.add(1, "");
        assertEquals(2, RecordChain.verify(lines).size());
        assertEquals("record 0 cannot be read",
                assertThrows(IllegalStateException.class, () -> RecordChain.verify(List.of("{\"position\":0}"))).getMessage());
    }
}
