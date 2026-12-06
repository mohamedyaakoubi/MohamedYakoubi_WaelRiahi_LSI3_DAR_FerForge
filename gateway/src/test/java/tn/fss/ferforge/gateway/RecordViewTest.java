package tn.fss.ferforge.gateway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tn.fss.ferforge.common.record.RecordChain;

/** The gateway's view of the record (design F16; threat model T61, T65). */
class RecordViewTest {

    @TempDir
    Path dir;

    private long now = 9_000_000_000L;
    private final RecordFixture f = new RecordFixture();
    private Path record;
    private Path comments;
    private RecordView view;

    @BeforeEach
    void files() {
        record = dir.resolve("journal.jsonl");
        comments = dir.resolve("feedback.jsonl");
        view = new RecordView(record, comments, () -> now);
        f.reviewer("rev-1", "team-02");
        f.reviewer("judge-1", "");
        f.score("s1", "rev-1", "R1", "team-01", "the first one works");
    }

    private void write() throws Exception {
        Files.writeString(record, RecordFixture.text(f.record));
        Files.writeString(comments, RecordFixture.text(f.comments));
    }

    @Test
    void noFileYetIsAnEmptyRecord() {
        RecordView.Snapshot s = view.snapshot();
        assertEquals(List.of(), s.links());
        assertEquals(new RecordView.Status(true, 0, RecordChain.GENESIS, 0, 0, 0, 0, 0, 0, -1), s.status());
    }

    @Test
    void theStatusIsTheAuditToolsCheck() throws Exception {
        write();
        RecordView.Snapshot s = view.snapshot();
        assertEquals(Map.of("ok", true, "records", 5, "head", s.links().get(4).hash(), "scores", 1, "scoresVerified", 1,
                "commandsVerified", 0, "commandsUnsigned", 2, "commentsMatched", 1, "problems", 0, "firstProblemAt", -1L),
                s.status().toMap());
        assertEquals(new RecordView.Reviewer(f.publicKey("rev-1"), "team-02"), s.reviewers().get("rev-1"));
        assertEquals("", s.reviewers().get("judge-1").ownTeam());
        assertEquals(Map.of("subject", 25), s.scores().get(0).marks());
        assertEquals("the first one works", s.words().get("s1").works());
    }

    @Test
    void aChangedMarkBreaksTheStatusAndNamesTheRecord() throws Exception {
        f.record.set(4, f.record.get(4).replace("\"subject\":25", "\"subject\":30"));
        write();
        RecordView.Snapshot s = view.snapshot();
        assertFalse(s.status().ok());
        assertEquals(4, s.status().firstProblemAt());
        assertEquals(List.of(), s.links(), "a broken chain shows no record as good");
    }

    @Test
    void aChangedOrUnreadableCommentIsAProblemWithNoRecordNumber() {
        f.comments.set(0, f.comments.get(0).replace("the first one works", "changed"));
        assertFalse(f.snapshot().status().ok());
        assertEquals(-1, f.snapshot().status().firstProblemAt());
        f.comments.set(0, "{broken");
        assertEquals(1, f.snapshot().status().problems());
    }

    @Test
    void aHalfWrittenLineWaitsForTheNextRead() throws Exception {
        write();
        String whole = Files.readString(record);
        Files.writeString(record, whole.substring(0, whole.length() - 20));
        assertTrue(view.snapshot().status().ok());
        assertEquals(4, view.snapshot().links().size());
        now += RecordView.MIN_INTERVAL_NANOS;
        Files.writeString(record, whole);
        assertEquals(5, view.snapshot().links().size());
    }

    @Test
    void aFileWithNoWholeLineYetIsAnEmptyRecord() throws Exception {
        Files.writeString(record, "");
        assertEquals(List.of(), RecordView.completeLines(record));
        Files.writeString(record, f.record.get(0));
        assertEquals(List.of(), RecordView.completeLines(record));
    }

    @Test
    void wordsWhoseScoreIsNotRecordedYetAreNoProblem() {
        f.record.remove(4);
        RecordView.Snapshot s = f.snapshot();
        assertTrue(s.status().ok());
        assertEquals(Map.of(), s.words());
    }

    @Test
    void theRecordIsReadAgainOnlyWhenItGrewAndAtMostOnceASecond() throws Exception {
        write();
        RecordView.Snapshot first = view.snapshot();
        f.score("s2", "judge-1", "R1", "team-02", "the second one works");
        write();
        now += RecordView.MIN_INTERVAL_NANOS - 1;
        assertSame(first, view.snapshot());
        now += 1;
        RecordView.Snapshot second = view.snapshot();
        assertEquals(6, second.links().size());
        now += RecordView.MIN_INTERVAL_NANOS;
        assertSame(second, view.snapshot(), "same size: not read again");
        f.reviewer("rev-9", "team-04");
        write();
        assertEquals("team-04", view.fresh().reviewers().get("rev-9").ownTeam());
        f.reviewer("rev-10", "team-04");
        write();
        assertEquals(8, view.snapshot().links().size(), "the read by fresh counts for the next second");
        assertEquals(10, view.fresh().links().size(), "fresh does not wait for the second");
    }

    @Test
    void anUnreadableFileKeepsTheLastGoodView() throws Exception {
        write();
        RecordView.Snapshot good = view.snapshot();
        Files.delete(record);
        Files.createDirectory(record);
        now += RecordView.MIN_INTERVAL_NANOS;
        assertSame(good, view.snapshot());
    }
}
