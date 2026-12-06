package tn.fss.ferforge.audit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.security.KeyPair;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tn.fss.ferforge.common.crypto.Ed25519Keys;
import tn.fss.ferforge.common.dto.Feedback;
import tn.fss.ferforge.common.dto.SignedCommand;
import tn.fss.ferforge.common.dto.SignedScore;
import tn.fss.ferforge.common.json.CanonicalJson;
import tn.fss.ferforge.common.record.RecordChain;
import tn.fss.ferforge.common.score.CommandPayload;
import tn.fss.ferforge.common.score.ScorePayload;

/** F10 and threat model T43 to T45: what the audit tool finds in a copy of the record. */
class AuditTest {

    private final KeyPair organizer = Ed25519Keys.generate();
    private final KeyPair judge = Ed25519Keys.generate();
    private final List<String> lines = new ArrayList<>();
    private final List<String> feedback = new ArrayList<>();
    private final Feedback words = new Feedback(Map.of("idea", "A clear idea, well argued."), "The demo works end to end.",
            "Add tests for the network cuts.", Map.of());
    private String prev = RecordChain.GENESIS;

    private void add(String type, Map<String, Object> payload) {
        RecordChain.Link link = RecordChain.link(lines.size(), type, payload, 1_765_000_000_000L + lines.size(), prev);
        lines.add(RecordChain.line(link));
        prev = link.hash();
    }

    private Map<String, Object> signed(String name, Map<String, Object> args, long seq, KeyPair key) {
        SignedCommand c = CommandPayload.sign(key.getPrivate(), name, args, seq);
        return Map.of("name", c.name(), "argsJson", c.argsJson(), "seq", c.seq(),
                "signature", Base64.getEncoder().encodeToString(c.signature()));
    }

    private void organizerAndJudge() {
        add("organizer-enrolled", Map.of("publicKey", Ed25519Keys.encodePublic(organizer.getPublic())));
        add("round-opened", Map.of("seq", 5L, "roundId", "R1", "durationSeconds", 600L, "nonce", "n1",
                "command", signed("open-round", Map.of("roundId", "R1", "durationSeconds", 600), 5, organizer)));
        add("judge-enrolled", Map.of("judgeId", "judge-1", "publicKey", Ed25519Keys.encodePublic(judge.getPublic()), "codeHash", "c"));
    }

    private void score(String scoreId, String judgeId, KeyPair key) {
        SignedScore s = ScorePayload.sign(key.getPrivate(), scoreId, "R1", "team-a", judgeId, Map.of("idea", 2), words, "n1");
        add("score", Map.of("scoreId", scoreId, "roundId", "R1", "teamId", "team-a", "judgeId", judgeId, "marks", Map.of("idea", 2),
                "bonus", List.of(), "feedbackHash", ScorePayload.feedbackHash(words), "nonce", "n1",
                "signature", Base64.getEncoder().encodeToString(s.signature())));
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("scoreId", scoreId);
        line.put("hash", ScorePayload.feedbackHash(words));
        line.put("comments", words.comments());
        line.put("works", words.works());
        line.put("improve", words.improve());
        line.put("bonus", words.bonus());
        feedback.add(CanonicalJson.write(line));
    }

    @Test
    void aSoundRecordPasses() {
        organizerAndJudge();
        score("s-1", "judge-1", judge);
        Audit.Report report = Audit.check(lines, feedback);
        assertEquals(List.of(), report.problems());
        assertEquals(4, report.records());
        assertEquals(1, report.scoresVerified());
        assertEquals(1, report.commandsVerified());
        assertEquals(1, report.commentsMatched());
        assertTrue(report.ok());
    }

    @Test
    void aChangedRecordStopsTheAuditAtThatRecord() {
        organizerAndJudge();
        score("s-1", "judge-1", judge);
        lines.set(3, lines.get(3).replace("\"idea\":2", "\"idea\":3"));
        Audit.Report report = Audit.check(lines, null);
        assertEquals(List.of("chain: record 3 does not match its fingerprint"), report.problems());
        assertFalse(report.ok());
    }

    @Test
    void aScoreNotSignedByItsJudgeIsFoundEvenInASoundChain() {
        organizerAndJudge();
        score("s-1", "judge-1", Ed25519Keys.generate()); // the chain is rebuilt around a forged score (T45)
        assertEquals(List.of("record 3: score s-1 is not signed by judge-1"), Audit.check(lines, null).problems());
    }

    @Test
    void aScoreFromAJudgeWhoNeverEnrolledIsFound() {
        organizerAndJudge();
        score("s-1", "judge-9", judge);
        assertEquals(List.of("record 3: score s-1 comes from judge-9, who never enrolled"), Audit.check(lines, null).problems());
    }

    @Test
    void organizerRecordsAreVerifiedOrSaidToBeUnsigned() {
        add("organizer-enrolled", Map.of("publicKey", Ed25519Keys.encodePublic(organizer.getPublic())));
        add("round-opened", Map.of("seq", 3L, "roundId", "R1", "durationSeconds", 600L)); // written before S5
        add("round-closed", Map.of("seq", 4L, "roundId", "R1",
                "command", signed("close-round", Map.of("roundId", "R1"), 4, Ed25519Keys.generate())));
        Audit.Report report = Audit.check(lines, null);
        assertEquals(1, report.commandsUnsigned());
        assertEquals(List.of("record 2: the command of round-closed is not signed by the organizer"), report.problems());
    }

    @Test
    void aSignedCommandMovedOntoAnotherRecordIsFound() {
        add("organizer-enrolled", Map.of("publicKey", Ed25519Keys.encodePublic(organizer.getPublic())));
        Map<String, Object> close = signed("close-round", Map.of("roundId", "R1"), 4, organizer);
        add("round-extended", Map.of("seq", 4L, "roundId", "R1", "extraSeconds", 600L, "command", close));
        add("round-closed", Map.of("seq", 9L, "roundId", "R1", "command", close));
        assertEquals(List.of("record 1: round-extended carries a close-round command",
                "record 2: the command number 4 does not match the record's 9"), Audit.check(lines, null).problems());
    }

    @Test
    void commentsAreCheckedAgainstTheFingerprintsTheJudgesSigned() {
        organizerAndJudge();
        score("s-1", "judge-1", judge);
        List<String> changed = new ArrayList<>(List.of(feedback.get(0).replace("The demo works", "The demo fails")));
        changed.add(feedback.get(0).replace("s-1", "s-404"));
        Audit.Report report = Audit.check(lines, changed);
        assertEquals(List.of("comments of s-1 do not match the fingerprint in the record",
                "comments of s-404 belong to no score in the record"), report.problems());
    }

    @Test
    void anUnreadableCommandOrOneBeforeAnyOrganizerIsAProblem() {
        add("round-opened", Map.of("seq", 1L, "roundId", "R1", "command", signed("open-round", Map.of("roundId", "R1"), 1, organizer)));
        add("organizer-enrolled", Map.of("publicKey", Ed25519Keys.encodePublic(organizer.getPublic())));
        add("round-closed", Map.of("seq", 2L, "roundId", "R1", "command", Map.of("name", "close-round", "seq", "two")));
        assertEquals(List.of("record 0: the command of round-opened is not signed by the organizer",
                "record 2: the command of round-closed cannot be read"), Audit.check(lines, null).problems());
    }

    @Test
    void aScoreWithAMissingFieldIsNotSigned() {
        organizerAndJudge();
        add("score", Map.of("scoreId", "s-2", "judgeId", "judge-1", "signature", "AAAA"));
        assertEquals(List.of("record 3: score s-2 is not signed by judge-1"), Audit.check(lines, null).problems());
    }

    @Test
    void unreadableCommentLinesAreProblemsAndBlankOnesAreSkipped() {
        organizerAndJudge();
        score("s-1", "judge-1", judge);
        Audit.Report report = Audit.check(lines, List.of("", feedback.get(0), "not json", "{\"scoreId\":\"s-1\",\"comments\":7}"));
        assertEquals(1, report.commentsMatched());
        assertEquals(List.of("comments of ? cannot be read", "comments of s-1 cannot be read"), report.problems());
    }

    @Test
    void theReportOfABrokenChainSaysNothingAfterItCanBeTrusted() {
        organizerAndJudge();
        lines.set(1, lines.get(1).replace("R1", "R9"));
        assertTrue(Audit.check(lines, feedback).commentsGiven());
        assertFalse(Audit.check(lines, null).commentsGiven());
        List<String> text = Audit.describe(Audit.check(lines, feedback), "journal.jsonl");
        assertEquals(List.of("Fer forge audit of journal.jsonl", "chain: broken, nothing after the first bad record can be trusted",
                "problems: 1", "  chain: record 1 does not match its fingerprint"), text);
    }

    @Test
    void theReportSaysWhatWasCheckedAndWhatWasNot() {
        organizerAndJudge();
        score("s-1", "judge-1", judge);
        List<String> text = Audit.describe(Audit.check(lines, null), "journal.jsonl");
        assertEquals("Fer forge audit of journal.jsonl", text.get(0));
        assertTrue(text.contains("chain: 4 records, ok; head fingerprint " + prev));
        assertTrue(text.contains("judges' signatures: 1 of 1 scores verified"));
        assertTrue(text.contains("organizer's signatures: 1 records verified, 0 written before commands were recorded"));
        assertTrue(text.contains("comments: not checked (no comments file given)"));
        assertEquals("problems: none", text.get(text.size() - 1));
    }

    private void choice(String recordedRanking, KeyPair key) {
        String hash = "a".repeat(64);
        add("ranking-chosen", Map.of("seq", 9L, "roundId", "R1", "ranking", recordedRanking, "reportHash", hash, "basedOnRecords", 3L,
                "reason", "one harsh judge", "command", signed("choose-ranking", Map.of("roundId", "R1", "ranking", "adjusted",
                        "reportHash", hash, "reason", "one harsh judge"), 9, key)));
    }

    private void digest(String recordedHash, KeyPair key) {
        String hash = "b".repeat(64);
        add("digest-approved", Map.of("seq", 10L, "roundId", "R1", "teamId", "team-a", "digestHash", recordedHash,
                "sentences", 2L, "command", signed("approve-digest", Map.of("roundId", "R1", "teamId", "team-a",
                        "digestHash", hash), 10, key)));
    }

    @Test
    void theOrganizersDigestApprovalIsVerifiedAndAnotherDigestIsFound() {
        organizerAndJudge();
        digest("b".repeat(64), organizer);
        assertEquals(List.of(), Audit.check(lines, null).problems());
        digest("c".repeat(64), organizer); // the signed command approved digest b (T74)
        digest("b".repeat(64), Ed25519Keys.generate());
        assertEquals(List.of("record 4: the recorded digest is not the one the organizer approved",
                "record 5: the command of digest-approved is not signed by the organizer"), Audit.check(lines, null).problems());
    }

    @Test
    void theOrganizersRankingChoiceIsVerified() {
        organizerAndJudge();
        choice("adjusted", organizer);
        Audit.Report report = Audit.check(lines, null);
        assertEquals(List.of(), report.problems());
        assertEquals(2, report.commandsVerified());
    }

    @Test
    void aRankingChoiceTheOrganizerDidNotMakeIsFound() {
        organizerAndJudge();
        choice("adjusted", Ed25519Keys.generate());
        choice("raw", organizer); // the signed command says adjusted (T57)
        assertEquals(List.of("record 3: the command of ranking-chosen is not signed by the organizer",
                "record 4: the recorded ranking choice is not the one the organizer signed"), Audit.check(lines, null).problems());
    }
}
