package tn.fss.ferforge.judge;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.KeyPair;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tn.fss.ferforge.common.crypto.Ed25519Keys;
import tn.fss.ferforge.common.dto.Feedback;
import tn.fss.ferforge.common.dto.Receipt;
import tn.fss.ferforge.common.dto.SignedScore;
import tn.fss.ferforge.common.score.ScorePayload;

/** F5, ADR 0014, threat model T31, T32 and the S3 failure rows: the judge's outbox on disk. */
class OutboxTest {

    @TempDir
    Path dir;

    private final KeyPair judge = Ed25519Keys.generate();

    private Path file() {
        return dir.resolve("judge-outbox.json");
    }

    private SignedScore evaluation(String scoreId, String round, String team) {
        return ScorePayload.sign(judge.getPrivate(), scoreId, round, team, "judge-1", Map.of("idea", 20, "code", 15),
                new Feedback(Map.of("idea", "A clear idea, well argued."), "The ranking moves live on every screen.",
                        "Explain how to start the server in the README.", Map.of("extra", "Uses a second language.")),
                "nonce-" + round);
    }

    private static Receipt receipt(String scoreId) {
        return new Receipt(scoreId, true, "", 12, "abcd", 1_000, new byte[64]);
    }

    @Test
    void aWaitingEvaluationSurvivesARestartExactlyAsSigned() throws Exception {
        SignedScore signed = evaluation("s-1", "R1", "team-a");
        Outbox.open(file()).add(signed, 5_000);
        Outbox again = Outbox.open(file());
        List<Outbox.Entry> waiting = again.waiting();
        assertEquals(1, waiting.size());
        Outbox.Entry entry = waiting.get(0);
        assertEquals(Outbox.State.WAITING, entry.state());
        assertEquals(5_000, entry.createdMillis());
        SignedScore back = entry.score();
        assertEquals(signed.scoreId(), back.scoreId());
        assertEquals(signed.marks(), back.marks());
        assertEquals(signed.feedback(), back.feedback());
        assertEquals(signed.nonce(), back.nonce());
        assertArrayEquals(signed.signature(), back.signature());
        assertTrue(ScorePayload.verify(back, Ed25519Keys.encodePublic(judge.getPublic())), "the signature still matches");
    }

    @Test
    void anEditedEvaluationNoLongerMatchesItsSignature() throws Exception {
        Outbox.open(file()).add(evaluation("s-1", "R1", "team-a"), 5_000);
        Files.writeString(file(), Files.readString(file(), StandardCharsets.UTF_8).replace("\"idea\":20", "\"idea\":30"),
                StandardCharsets.UTF_8);
        SignedScore edited = Outbox.open(file()).waiting().get(0).score();
        assertEquals(30, edited.marks().get("idea"));
        assertFalse(ScorePayload.verify(edited, Ed25519Keys.encodePublic(judge.getPublic())), "the server will refuse it");
    }

    @Test
    void aReceivedEvaluationKeepsItsReceiptButNotItsWords() throws Exception {
        Outbox outbox = Outbox.open(file());
        outbox.add(evaluation("s-1", "R1", "team-a"), 5_000);
        outbox.received("s-1", receipt("s-1"));
        Outbox again = Outbox.open(file());
        Outbox.Entry entry = again.entries().get(0);
        assertEquals(Outbox.State.RECEIVED, entry.state());
        assertNull(entry.score());
        assertEquals(12, entry.receipt().position());
        assertTrue(again.waiting().isEmpty());
        String text = Files.readString(file(), StandardCharsets.UTF_8);
        assertFalse(text.contains("well argued"), "the comment left the file");
        assertFalse(text.contains("Uses a second language"), "the bonus reason left the file");
    }

    @Test
    void aRefusedEvaluationKeepsItsWordsAndItsReason() throws Exception {
        Outbox outbox = Outbox.open(file());
        outbox.add(evaluation("s-1", "R1", "team-a"), 5_000);
        outbox.refused("s-1", "round closed");
        Outbox.Entry entry = Outbox.open(file()).entries().get(0);
        assertEquals(Outbox.State.REFUSED, entry.state());
        assertEquals("round closed", entry.reason());
        assertEquals("A clear idea, well argued.", entry.score().feedback().comments().get("idea"));
    }

    @Test
    void aReceiptThatDoesNotVerifyIsKeptApartFromReceived() throws Exception {
        Outbox outbox = Outbox.open(file());
        outbox.add(evaluation("s-1", "R1", "team-a"), 5_000);
        outbox.unverified("s-1", receipt("s-1"), "the receipt is not signed by the server's key");
        Outbox.Entry entry = Outbox.open(file()).entries().get(0);
        assertEquals(Outbox.State.UNVERIFIED, entry.state());
        assertEquals("the receipt is not signed by the server's key", entry.reason());
        assertEquals(12, entry.receipt().position());
    }

    @Test
    void oneEvaluationPerTeamAndRoundUnlessTheFirstWasRefused() throws Exception {
        Outbox outbox = Outbox.open(file());
        outbox.add(evaluation("s-1", "R1", "team-a"), 1);
        assertEquals("an evaluation of team-a in round R1 is already waiting",
                assertThrows(IllegalStateException.class, () -> outbox.add(evaluation("s-2", "R1", "team-a"), 2)).getMessage());
        outbox.received("s-1", receipt("s-1"));
        assertEquals("an evaluation of team-a in round R1 was already received",
                assertThrows(IllegalStateException.class, () -> outbox.add(evaluation("s-3", "R1", "team-a"), 3)).getMessage());
        outbox.add(evaluation("s-4", "R2", "team-a"), 4); // another round
        outbox.add(evaluation("s-5", "R1", "team-b"), 5); // another team
        outbox.add(evaluation("s-6", "R1", "team-c"), 6);
        outbox.refused("s-6", "wrong round nonce");
        outbox.add(evaluation("s-7", "R1", "team-c"), 7); // a new one after a refusal
        assertEquals(List.of("s-4", "s-5", "s-7"), outbox.waiting().stream().map(Outbox.Entry::scoreId).toList());
        assertEquals("s-7", outbox.latest("R1", "team-c").orElseThrow().scoreId());
    }

    @Test
    void triesAreCountedAndKept() throws Exception {
        Outbox outbox = Outbox.open(file());
        outbox.add(evaluation("s-1", "R1", "team-a"), 1);
        outbox.tried("s-1");
        outbox.tried("s-1");
        assertEquals(2, Outbox.open(file()).waiting().get(0).tries());
    }

    @Test
    void aDamagedFileIsKeptAsideAndANewOutboxStarts() throws Exception {
        Files.writeString(file(), "{\"entries\": [ {\"scoreId\": ", StandardCharsets.UTF_8);
        Outbox outbox = Outbox.open(file());
        assertTrue(outbox.entries().isEmpty());
        assertTrue(outbox.problem().startsWith("the outbox file was damaged; it was kept as judge-outbox.json.damaged-"),
                outbox.problem());
        try (Stream<Path> files = Files.list(dir)) {
            assertEquals(1, files.filter(p -> p.getFileName().toString().startsWith("judge-outbox.json.damaged-")).count());
        }
        assertEquals("", Outbox.open(dir.resolve("other.json")).problem());
    }

    @Test
    void theOutboxIsReadableByItsOwnerOnly() throws Exception {
        assumeTrue(dir.getFileSystem().supportedFileAttributeViews().contains("posix"), "POSIX permissions only");
        Outbox.open(file()).add(evaluation("s-1", "R1", "team-a"), 1);
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file())));
    }
}
