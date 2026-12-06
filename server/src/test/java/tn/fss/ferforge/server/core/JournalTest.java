package tn.fss.ferforge.server.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** F10 and threat model T4: the record is a hash chain, written to disk, and checked when read back. */
class JournalTest {

    @TempDir
    Path dir;

    @Test
    void eachRecordPointsToThePreviousOne() throws Exception {
        try (Journal journal = Journal.open(dir.resolve("j.jsonl"))) {
            var first = journal.append("score", Map.of("teamId", "team-A"), 1000);
            var second = journal.append("score", Map.of("teamId", "team-B"), 2000);
            assertEquals(Journal.GENESIS, first.prevHash());
            assertEquals(first.hash(), second.prevHash());
            assertEquals(0, first.position());
            assertEquals(1, second.position());
        }
    }

    @Test
    void reopeningReadsAndChecksTheWholeChain() throws Exception {
        Path file = dir.resolve("j.jsonl");
        String lastHash;
        try (Journal journal = Journal.open(file)) {
            journal.append("score", Map.of("teamId", "team-A"), 1000);
            lastHash = journal.append("score", Map.of("teamId", "team-B"), 2000).hash();
        }
        try (Journal again = Journal.open(file)) {
            assertEquals(2, again.size());
            assertEquals(lastHash, again.headHash());
            var third = again.append("score", Map.of("teamId", "team-A"), 3000);
            assertEquals(lastHash, third.prevHash());
        }
    }

    @Test
    void anEditedRecordIsDetected() throws Exception {
        Path file = dir.resolve("j.jsonl");
        try (Journal journal = Journal.open(file)) {
            journal.append("score", Map.of("teamId", "team-A", "tenths", 60), 1000);
            journal.append("score", Map.of("teamId", "team-B", "tenths", 70), 2000);
        }
        String text = Files.readString(file, StandardCharsets.UTF_8).replace("\"tenths\":60", "\"tenths\":90");
        Files.writeString(file, text, StandardCharsets.UTF_8);
        var error = assertThrows(IllegalStateException.class, () -> Journal.open(file));
        assertEquals("record 0 does not match its fingerprint", error.getMessage());
    }

    @Test
    void afterAFailedWriteNothingMoreIsWrittenOrKept() throws Exception {
        Journal journal = Journal.open(dir.resolve("j.jsonl"));
        journal.append("score", Map.of("teamId", "team-A"), 1000);
        journal.close(); // the disk "fails": the channel is gone
        var first = assertThrows(IllegalStateException.class,
                () -> journal.append("score", Map.of("teamId", "team-B"), 2000));
        assertEquals("could not write the record to disk", first.getMessage());
        var second = assertThrows(IllegalStateException.class,
                () -> journal.append("score", Map.of("teamId", "team-C"), 3000));
        assertEquals("an earlier write to the record failed; restart the server", second.getMessage());
        assertEquals(1, journal.size());
        assertEquals(1, journal.entries().size());
    }

    @Test
    void aDeletedRecordIsDetected() throws Exception {
        Path file = dir.resolve("j.jsonl");
        try (Journal journal = Journal.open(file)) {
            journal.append("score", Map.of("teamId", "team-A"), 1000);
            journal.append("score", Map.of("teamId", "team-B"), 2000);
            journal.append("score", Map.of("teamId", "team-C"), 3000);
        }
        List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        Files.write(file, List.of(lines.get(0), lines.get(2)), StandardCharsets.UTF_8);
        var error = assertThrows(IllegalStateException.class, () -> Journal.open(file));
        assertEquals("record 1 does not follow record 0", error.getMessage());
    }

    @Test
    void aSliceOfTheRecordStopsAtItsEndWhateverTheCountAsked() throws Exception {
        try (Journal journal = Journal.open(dir.resolve("slice.jsonl"))) {
            for (int i = 0; i < 4; i++) {
                journal.append("score", java.util.Map.of("n", i), 1_000L);
            }
            assertEquals(2, journal.from(1, 2).size());
            assertEquals(3, journal.from(1, Integer.MAX_VALUE).size(), "start + count must not overflow");
            assertEquals(0, journal.from(9, 5).size());
            assertEquals(4, journal.from(-3, 10).size());
            assertEquals(0, journal.from(0, -1).size());
        }
    }
}
