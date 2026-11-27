package tn.fss.ferforge.server.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tn.fss.ferforge.common.dto.Feedback;

/** Threat model T26 and T27: the words are kept apart from the record and cannot change unseen. */
class FeedbackStoreTest {

    @TempDir
    Path dir;

    private static final Feedback WORDS = new Feedback(Map.of("idea", "Original and useful idea."),
            "The demo shows every part.", "Explain the audit tool.", Map.of("extra", "Docker image ready."));

    @Test
    void wordsAreStoredAndReadBackAfterAReopen() throws Exception {
        Path file = dir.resolve("feedback.jsonl");
        try (FeedbackStore store = FeedbackStore.open(file)) {
            store.append("s-1", WORDS);
            assertEquals(WORDS, store.get("s-1").orElseThrow());
        }
        try (FeedbackStore again = FeedbackStore.open(file)) {
            assertEquals(WORDS, again.get("s-1").orElseThrow());
        }
    }

    @Test
    void anEditedTextStopsTheStart() throws Exception {
        Path file = dir.resolve("feedback.jsonl");
        try (FeedbackStore store = FeedbackStore.open(file)) {
            store.append("s-1", WORDS);
        }
        Files.writeString(file, Files.readString(file, StandardCharsets.UTF_8).replace("Original", "Copied"), StandardCharsets.UTF_8);
        var error = assertThrows(IllegalStateException.class, () -> FeedbackStore.open(file));
        assertEquals("the words of score s-1 do not match their fingerprint", error.getMessage());
    }

    @Test
    void afterAFailedWriteNothingMoreIsWritten() throws Exception {
        FeedbackStore store = FeedbackStore.open(dir.resolve("feedback.jsonl"));
        store.close(); // the disk "fails"
        assertEquals("could not write the feedback to disk",
                assertThrows(IllegalStateException.class, () -> store.append("s-1", WORDS)).getMessage());
        assertEquals("an earlier write of feedback failed; restart the server",
                assertThrows(IllegalStateException.class, () -> store.append("s-2", WORDS)).getMessage());
    }
}
