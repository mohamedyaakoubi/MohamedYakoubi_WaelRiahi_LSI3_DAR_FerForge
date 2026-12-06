package tn.fss.ferforge.server.offsite;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tn.fss.ferforge.common.dto.Feedback;
import tn.fss.ferforge.common.score.ScorePayload;
import tn.fss.ferforge.server.core.FeedbackStore;
import tn.fss.ferforge.server.core.Journal;

/** N7 and threat model T48: a restore writes only a copy that verifies, and only into an empty folder. */
class RestoreTest {

    @TempDir
    Path dir;

    private List<String> recordLines;
    private List<String> commentLines;
    private Path original;

    private void event() throws Exception {
        original = dir.resolve("original");
        Files.createDirectories(original);
        try (Journal journal = Journal.open(original.resolve("journal.jsonl"));
             FeedbackStore feedback = FeedbackStore.open(original.resolve("feedback.jsonl"))) {
            journal.append("round-opened", Map.of("roundId", "R1"), 1_000L);
            for (String id : List.of("s-1", "s-2")) {
                Feedback words = new Feedback(Map.of("idea", "Clear for " + id), "It works.", "Add tests.", Map.of());
                feedback.append(id, words);
                journal.append("score", Map.of("scoreId", id, "feedbackHash", ScorePayload.feedbackHash(words)), 2_000L);
            }
            recordLines = journal.entries().stream().map(Journal::line).toList();
            commentLines = new ArrayList<>(List.of(feedback.lineOf("s-1").orElseThrow(), feedback.lineOf("s-2").orElseThrow()));
        }
    }

    @Test
    void aSoundCopyGivesBackTheSameFilesTheServerWrote() throws Exception {
        event();
        Path restored = dir.resolve("restored");
        Restore.Result result = Restore.into(restored, recordLines, commentLines);
        assertEquals(3, result.records());
        assertEquals(2, result.comments());
        assertArrayEquals(Files.readAllBytes(original.resolve("journal.jsonl")), Files.readAllBytes(restored.resolve("journal.jsonl")));
        assertArrayEquals(Files.readAllBytes(original.resolve("feedback.jsonl")), Files.readAllBytes(restored.resolve("feedback.jsonl")));
        try (Journal again = Journal.open(restored.resolve("journal.jsonl"))) {
            assertEquals(result.head(), again.headHash(), "the server starts from the restored record");
        }
    }

    @Test
    void aChangedRecordIsRefusedAndNothingIsWritten() throws Exception {
        event();
        List<String> changed = new ArrayList<>(recordLines);
        changed.set(1, changed.get(1).replace("s-1", "s-9"));
        Path restored = dir.resolve("restored");
        assertEquals("record 1 does not match its fingerprint",
                assertThrows(IllegalStateException.class, () -> Restore.into(restored, changed, commentLines)).getMessage());
        assertFalse(Files.exists(restored.resolve("journal.jsonl")));
    }

    @Test
    void changedOrMissingWordsAreRefused() throws Exception {
        event();
        List<String> changed = List.of(commentLines.get(0).replace("It works.", "It fails."), commentLines.get(1));
        assertEquals("the words of s-1 do not match the fingerprint in the record",
                assertThrows(IllegalStateException.class, () -> Restore.into(dir.resolve("a"), recordLines, changed)).getMessage());
        assertEquals("the words of s-2 are missing from the copy",
                assertThrows(IllegalStateException.class, () -> Restore.into(dir.resolve("b"), recordLines, commentLines.subList(0, 1)))
                        .getMessage());
        assertFalse(Files.exists(dir.resolve("a").resolve("feedback.jsonl")));
    }

    @Test
    void aFolderThatAlreadyHoldsARecordIsNeverOverwritten() throws Exception {
        event();
        byte[] before = Files.readAllBytes(original.resolve("journal.jsonl"));
        assertEquals("the folder already holds a record: restore into an empty folder",
                assertThrows(IllegalStateException.class, () -> Restore.into(original, recordLines, commentLines)).getMessage());
        assertArrayEquals(before, Files.readAllBytes(original.resolve("journal.jsonl")));
    }

    @Test
    void theReportLineSaysWhatWasRestored() throws Exception {
        event();
        Restore.Result result = Restore.into(dir.resolve("r"), recordLines, commentLines);
        assertEquals("restored 3 records (head " + result.head() + ") and the words of 2 scores",
                result.describe());
    }
}
