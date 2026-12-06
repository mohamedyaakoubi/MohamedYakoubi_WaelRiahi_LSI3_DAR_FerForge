package tn.fss.ferforge.server.offsite;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tn.fss.ferforge.common.dto.Feedback;
import tn.fss.ferforge.common.score.ScorePayload;
import tn.fss.ferforge.server.core.FeedbackStore;
import tn.fss.ferforge.server.core.Journal;

/**
 * N3, N7 and threat model T47, T48 against a real PostgreSQL (embedded; Neon in production runs
 * PostgreSQL 18, the tests 14: the SQL is plain). PostgreSQL refuses to run as root, so the test is
 * skipped in a root container and runs in CI and on the laptops.
 */
class JdbcOffsiteStoreTest {

    private static EmbeddedPostgres postgres;

    @TempDir
    Path dir;

    @BeforeAll
    static void startPostgres() throws Exception {
        assumeFalse("root".equals(System.getProperty("user.name")), "PostgreSQL does not run as root: this test runs in CI");
        postgres = EmbeddedPostgres.start();
    }

    @AfterAll
    static void stopPostgres() throws Exception {
        if (postgres != null) {
            postgres.close();
        }
    }

    private static JdbcOffsiteStore store(String event) {
        Properties properties = new Properties();
        properties.setProperty("user", "postgres");
        return new JdbcOffsiteStore(postgres.getJdbcUrl("postgres", "postgres"), properties, event);
    }

    private static OffsiteStore.RecordLine record(long position, String hash) {
        return new OffsiteStore.RecordLine(position, hash.repeat(64).substring(0, 64), "line " + position);
    }

    @Test
    void recordsAreStoredOnceAndTheCopySaysWhereItStands() throws Exception {
        JdbcOffsiteStore store = store("e-once");
        assertEquals(0, store.nextPosition());
        store.write(List.of(record(0, "a"), record(1, "b")), List.of(new OffsiteStore.CommentLine("s-1", "words")));
        store.write(List.of(record(1, "b"), record(2, "c")), List.of(new OffsiteStore.CommentLine("s-1", "words")));
        assertEquals(3, store.nextPosition());
        assertEquals(List.of("line 0", "line 1", "line 2"), store.recordLines());
        assertEquals(List.of("words"), store.commentLines());
        assertEquals(0, store("e-other").nextPosition(), "each event has its own rows");
    }

    @Test
    void aDifferingRecordIsRefusedAndNothingOfItsBatchIsKept() throws Exception {
        JdbcOffsiteStore store = store("e-differ");
        store.write(List.of(record(0, "a")), List.of());
        OffsiteStore.OffsiteMismatch e = assertThrows(OffsiteStore.OffsiteMismatch.class,
                () -> store.write(List.of(record(0, "z"), record(1, "b")), List.of()));
        assertEquals("record 0 differs in the copy", e.getMessage());
        assertEquals(1, store.nextPosition(), "record 1 of the refused batch was rolled back");
        assertThrows(OffsiteStore.OffsiteMismatch.class,
                () -> { store.write(List.of(), List.of(new OffsiteStore.CommentLine("s-1", "words")));
                        store.write(List.of(), List.of(new OffsiteStore.CommentLine("s-1", "other words"))); });
    }

    @Test
    void aWholeEventCopiedOffSiteIsRestoredIntoTheSameFiles() throws Exception {
        Path original = dir.resolve("original");
        Files.createDirectories(original);
        JdbcOffsiteStore store = store("e-restore");
        try (Journal journal = Journal.open(original.resolve("journal.jsonl"));
             FeedbackStore feedback = FeedbackStore.open(original.resolve("feedback.jsonl"))) {
            journal.append("round-opened", Map.of("roundId", "R1"), 1_000L);
            Feedback words = new Feedback(Map.of("idea", "Clear."), "It works.", "Add tests.", Map.of());
            feedback.append("s-1", words);
            journal.append("score", Map.of("scoreId", "s-1", "feedbackHash", ScorePayload.feedbackHash(words)), 2_000L);
            OffsiteCopy copy = new OffsiteCopy(journal, feedback, store, 500);
            copy.tick(0);
            assertEquals("copied up to record 1", copy.state());
        }
        Path restored = dir.resolve("restored");
        Restore.Result result = Restore.into(restored, store.recordLines(), store.commentLines());
        assertEquals(2, result.records());
        assertArrayEquals(Files.readAllBytes(original.resolve("journal.jsonl")), Files.readAllBytes(restored.resolve("journal.jsonl")));
        assertArrayEquals(Files.readAllBytes(original.resolve("feedback.jsonl")), Files.readAllBytes(restored.resolve("feedback.jsonl")));
    }
}
