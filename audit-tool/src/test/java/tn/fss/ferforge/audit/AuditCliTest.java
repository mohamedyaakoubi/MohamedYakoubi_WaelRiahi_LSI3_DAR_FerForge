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
        assertTrue(text.startsWith("Fer forge audit of journal.jsonl"), text);
        assertTrue(text.strip().endsWith("problems: none"), text);
    }

    @Test
    void theReportIsPlainAsciiSoEveryConsoleShowsItTheSame() throws Exception {
        assertEquals(0, run(record(false).toString()));
        String text = out.toString(StandardCharsets.UTF_8);
        assertTrue(text.chars().allMatch(c -> c < 128), "a Windows console showed the e with an accent as a broken character (issue #5): " + text);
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

    private static MirrorNode mirror(String topicBody, String messagesBody) {
        return new MirrorNode(path -> path.contains("/messages") ? messagesBody : topicBody);
    }

    private static String anchorMessage(long position, String head) {
        String base64 = java.util.Base64.getEncoder().encodeToString(new tn.fss.ferforge.common.record.Anchor("e", position, head).toMessage());
        return "{\"messages\":[{\"sequence_number\":1,\"consensus_timestamp\":\"1765000000.1\",\"message\":\"" + base64
                + "\"}],\"links\":{\"next\":null}}";
    }

    private static final String SOUND_TOPIC = "{\"admin_key\":null,\"submit_key\":{\"_type\":\"ED25519\",\"key\":\"ab\"},\"deleted\":false}";

    @Test
    void withAnchorsTheLedgerIsComparedWithTheRecord() throws Exception {
        Path file = record(false);
        String head = RecordChain.parse(Files.readAllLines(file).get(1)).hash();
        assertEquals(0, AuditCli.run(new String[] {file.toString(), "--anchors", "0.0.77", "--event", "e"},
                new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(err, true, StandardCharsets.UTF_8),
                mirror(SOUND_TOPIC, anchorMessage(1, head))));
        String text = out.toString(StandardCharsets.UTF_8);
        assertTrue(text.contains("anchors: 1 checked; the record is anchored up to record 1 (consensus time 1765000000.1); no later record"), text);
        assertTrue(text.strip().endsWith("problems: none"), text);
    }

    @Test
    void anAnchorThatDisagreesGivesExitCode1() throws Exception {
        Path file = record(false);
        assertEquals(1, AuditCli.run(new String[] {file.toString(), "--anchors", "0.0.77", "--event", "e"},
                new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(err, true, StandardCharsets.UTF_8),
                mirror(SOUND_TOPIC, anchorMessage(1, "f".repeat(64)))));
        String text = out.toString(StandardCharsets.UTF_8);
        assertTrue(text.contains("problems: 1"), text);
        assertTrue(text.contains("  anchor: anchor 1 (consensus time 1765000000.1) names record 1 with another fingerprint"), text);
    }

    @Test
    void anchorsNeedATopicAndAnEvent() throws Exception {
        assertEquals(2, run(record(false).toString(), "--anchors", "0.0.77"));
        assertEquals(2, run(record(false).toString(), "--event", "e", "--anchors"));
        assertEquals(2, run(record(false).toString(), "--anchors", "0.0.77", "--event"));
        err.reset();
        assertEquals(2, run(record(false).toString(), "--unknown"));
        assertTrue(err.toString(StandardCharsets.UTF_8).startsWith("usage:"));
    }

    @Test
    void aBrokenChainIsNeverComparedWithTheLedger() throws Exception {
        int[] calls = {0};
        MirrorNode counting = new MirrorNode(path -> {
            calls[0]++;
            return SOUND_TOPIC;
        });
        assertEquals(1, AuditCli.run(new String[] {record(true).toString(), "--anchors", "0.0.77", "--event", "e"},
                new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(err, true, StandardCharsets.UTF_8), counting));
        assertEquals(0, calls[0]);
    }

    @Test
    void theReportHasExactlyOneProblemsLine() throws Exception {
        Path file = record(false);
        String head = RecordChain.parse(Files.readAllLines(file).get(1)).hash();
        AuditCli.run(new String[] {file.toString(), "--anchors", "0.0.77", "--event", "e"},
                new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(err, true, StandardCharsets.UTF_8),
                mirror(SOUND_TOPIC, anchorMessage(1, head)));
        assertEquals(1, out.toString(StandardCharsets.UTF_8).lines().filter(l -> l.startsWith("problems:")).count());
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
