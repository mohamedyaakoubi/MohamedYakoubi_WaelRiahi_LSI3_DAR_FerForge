package tn.fss.ferforge.server.offsite;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tn.fss.ferforge.common.dto.Feedback;
import tn.fss.ferforge.server.core.FeedbackStore;
import tn.fss.ferforge.server.core.Journal;

/** N3, N7 and the S5 failure rows: the copy follows the record, after the receipt, whatever Neon does. */
class OffsiteCopyTest {

    @TempDir
    Path dir;

    private Journal journal;
    private FeedbackStore feedback;
    private final MemoryStore store = new MemoryStore();

    /** A copy in memory that can be made to fail, and counts its calls. */
    static final class MemoryStore implements OffsiteStore {
        final TreeMap<Long, RecordLine> records = new TreeMap<>();
        final Map<String, String> comments = new TreeMap<>();
        int calls;
        boolean down;
        Long reportedNext;

        @Override
        public long nextPosition() throws Exception {
            calls++;
            if (down) {
                throw new java.sql.SQLException("connection refused");
            }
            if (reportedNext != null) {
                return reportedNext;
            }
            return records.isEmpty() ? 0 : records.lastKey() + 1;
        }

        @Override
        public void write(List<RecordLine> lines, List<CommentLine> words) throws Exception {
            calls++;
            if (down) {
                throw new java.sql.SQLException("connection refused");
            }
            for (RecordLine line : lines) {
                RecordLine there = records.get(line.position());
                if (there != null && !there.hash().equals(line.hash())) {
                    throw new OffsiteMismatch("record " + line.position() + " differs in the copy");
                }
            }
            lines.forEach(line -> records.put(line.position(), line));
            words.forEach(w -> comments.put(w.scoreId(), w.line()));
        }

        @Override
        public List<String> recordLines() {
            return records.values().stream().map(RecordLine::line).toList();
        }

        @Override
        public List<String> commentLines() {
            return new ArrayList<>(comments.values());
        }
    }

    @BeforeEach
    void setUp() throws Exception {
        journal = Journal.open(dir.resolve("journal.jsonl"));
        feedback = FeedbackStore.open(dir.resolve("feedback.jsonl"));
    }

    @AfterEach
    void tearDown() throws Exception {
        journal.close();
        feedback.close();
    }

    private void records(int count) {
        for (int i = 0; i < count; i++) {
            journal.append("round-opened", Map.of("roundId", "R" + i), 1_000L + i);
        }
    }

    private void score(String scoreId) {
        Feedback words = new Feedback(Map.of(), "It works.", "Add tests.", Map.of());
        feedback.append(scoreId, words);
        journal.append("score", Map.of("scoreId", scoreId), 2_000L);
    }

    @Test
    void everyRecordIsCopiedInBatchesWithTheWordsOfEachScore() {
        records(3);
        score("s-1");
        records(2);
        OffsiteCopy copy = new OffsiteCopy(journal, feedback, store, 2);
        for (int i = 0; i < 4; i++) {
            copy.tick(i * 10_000L);
        }
        assertEquals(6, store.records.size());
        assertEquals(List.of(Journal.line(journal.entries().get(3))), store.recordLines().subList(3, 4));
        assertEquals(Map.of("s-1", feedback.lineOf("s-1").orElseThrow()), store.comments);
        assertEquals("copied up to record 5", copy.state());
    }

    @Test
    void withNothingNewNeonIsNotCalledSoItCanSleep() {
        records(2);
        OffsiteCopy copy = new OffsiteCopy(journal, feedback, store, 500);
        copy.tick(0);
        int calls = store.calls;
        for (int i = 1; i <= 100; i++) {
            copy.tick(i * 2_000L);
        }
        assertEquals(calls, store.calls, "no call while nothing changed");
        records(1);
        copy.tick(300_000L);
        assertEquals(3, store.records.size());
    }

    @Test
    void whenNeonIsDownTheCopyWaitsLongerEachTimeThenCatchesUp() {
        records(2);
        store.down = true;
        OffsiteCopy copy = new OffsiteCopy(journal, feedback, store, 500);
        copy.tick(0);
        assertTrue(copy.state().startsWith("Neon does not answer"), copy.state());
        int calls = store.calls;
        copy.tick(500); // before the first wait of 1 s is over
        assertEquals(calls, store.calls);
        copy.tick(1_000);
        copy.tick(2_500); // the second wait is 2 s: still waiting
        assertEquals(calls + 1, store.calls);
        for (long t = 3_000; t < 600_000; t += 1_000) {
            copy.tick(t);
        }
        assertTrue(store.calls - calls < 20, "the waits grew up to 60 s: " + (store.calls - calls) + " tries in 10 minutes");
        store.down = false;
        records(1);
        copy.tick(700_000);
        assertEquals(3, store.records.size());
        assertEquals("copied up to record 2", copy.state());
    }

    @Test
    void aCopyStartedLaterGoesOnFromWhatNeonHolds() {
        records(4);
        new OffsiteCopy(journal, feedback, store, 500).tick(0);
        records(2);
        int calls = store.calls;
        OffsiteCopy afterRestart = new OffsiteCopy(journal, feedback, store, 500);
        afterRestart.tick(0);
        assertEquals(6, store.records.size());
        assertEquals(calls + 2, store.calls, "one call to read where the copy stands, one write");
    }

    @Test
    void aCopyHoldingExactlyThisServersRecordsIsNotAMismatch() {
        records(2);
        OffsiteCopy first = new OffsiteCopy(journal, feedback, store, 500);
        first.tick(0);
        OffsiteCopy again = new OffsiteCopy(journal, feedback, store, 500);
        again.tick(0); // the copy holds 2, this server 2
        assertEquals("not started", again.state(), "nothing to do, and not stopped");
        records(1);
        again.tick(1);
        assertEquals("copied up to record 2", again.state());
    }

    @Test
    void theRetryComesExactlyAtTheEndOfTheWaitWhichIsSaidInSeconds() {
        records(1);
        store.down = true;
        OffsiteCopy copy = new OffsiteCopy(journal, feedback, store, 500);
        copy.tick(10_000);
        assertEquals("Neon does not answer; next try in 1 s (SQLException)", copy.state());
        store.down = false;
        copy.tick(10_999);
        assertEquals(0, store.records.size(), "one millisecond early");
        copy.tick(11_000);
        assertEquals(1, store.records.size());
    }

    @Test
    void aCopyHoldingMoreRecordsThanThisServerStopsTheCopy() {
        records(2);
        for (long i = 0; i < 3; i++) {
            store.records.put(i, new OffsiteStore.RecordLine(i, "e".repeat(64), "a record of another server"));
        }
        OffsiteCopy copy = new OffsiteCopy(journal, feedback, store, 500);
        copy.tick(0);
        assertEquals("stopped: the copy holds 3 records, this server only 2", copy.state());
        int calls = store.calls;
        records(5);
        copy.tick(100_000);
        assertEquals(calls, store.calls, "a stopped copy stays stopped until the organizer looks");
    }

    @Test
    void aRecordThatDiffersInTheCopyStopsIt() {
        records(3);
        store.reportedNext = 1L; // another server wrote record 1 in the meantime
        store.records.put(1L, new OffsiteStore.RecordLine(1, "f".repeat(64), "another line"));
        OffsiteCopy copy = new OffsiteCopy(journal, feedback, store, 500);
        copy.tick(0);
        assertEquals("stopped: record 1 differs in the copy", copy.state());
    }
}
