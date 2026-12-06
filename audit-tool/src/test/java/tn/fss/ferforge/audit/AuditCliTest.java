package tn.fss.ferforge.audit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tn.fss.ferforge.common.record.RecordChain;

/** F10: the audit as anyone runs it, with its exit codes. */
class AuditCliTest {

    @TempDir
    Path dir;

    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final ByteArrayOutputStream err = new ByteArrayOutputStream();

    private int run(String... args) {
        return AuditCli.run(args, new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(err, true, StandardCharsets.UTF_8));
    }

    private Path record(boolean tampered) throws Exception {
        RecordChain.Link first = RecordChain.link(0, "round-closed", Map.of("roundId", "R1"), 1_000L, RecordChain.GENESIS);
        RecordChain.Link second = RecordChain.link(1, "round-closed", Map.of("roundId", "R2"), 2_000L, first.hash());
        String line = RecordChain.line(second);
        Path file = dir.resolve("journal.jsonl");
        Files.write(file, List.of(RecordChain.line(first), tampered ? line.replace("R2", "R3") : line), StandardCharsets.UTF_8);
        return file;
    }

    @Test
    void aSoundRecordEndsWithNoProblemAndExitCode0() throws Exception {
        assertEquals(0, run(record(false).toString()));
        String text = out.toString(StandardCharsets.UTF_8);
        assertTrue(text.startsWith("Fer forgé audit of journal.jsonl"), text);
        assertTrue(text.strip().endsWith("problems: none"), text);
    }

    @Test
    void aChangedRecordGivesExitCode1AndNamesTheRecord() throws Exception {
        assertEquals(1, run(record(true).toString()));
        String text = out.toString(StandardCharsets.UTF_8);
        assertTrue(text.contains("chain: broken, nothing after the first bad record can be trusted"), text);
        assertTrue(text.contains("  chain: record 1 does not match its fingerprint"), text);
    }

    @Test
    void theCommentsFileIsReadWhenGiven() throws Exception {
        Path comments = dir.resolve("feedback.jsonl");
        Files.writeString(comments, "", StandardCharsets.UTF_8);
        assertEquals(0, run(record(false).toString(), comments.toString()));
        assertTrue(out.toString(StandardCharsets.UTF_8).contains("comments: 0 match the fingerprints the judges signed"));
    }

    @Test
    void missingFilesOrWrongArgumentsGiveExitCode2() throws Exception {
        assertEquals(2, run());
        assertTrue(err.toString(StandardCharsets.UTF_8).startsWith("usage:"));
        assertEquals(2, run("a", "b", "c"));
        assertEquals(2, run(dir.resolve("absent.jsonl").toString()));
        assertTrue(err.toString(StandardCharsets.UTF_8).contains("cannot read the files"));
    }
}
