package tn.fss.ferforge.server.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tn.fss.ferforge.common.dto.CommandResult;
import tn.fss.ferforge.common.dto.Feedback;

/**
 * Design F14 b and threat model T72 to T74: the comments a digest is drafted from, and the
 * organizer's approval of one exact draft, by a signed command written to the record while the
 * text stays out of it.
 */
class DigestApprovalTest {

    @TempDir
    Path dir;

    private EngineFixture f;
    private KeyPair j1;
    private KeyPair j2;
    private final List<Map<String, String>> sentences = List.of(Map.of("text", "The demo works.", "source", "c1"));

    @BeforeEach
    void setUp() throws Exception {
        f = new EngineFixture(dir).organizer().event(EngineFixture.peerGrid());
        j1 = f.judge("j1");
        j2 = f.judge("j2");
        f.openRound("R1", 600);
        var receipt = f.engine.submit(f.evaluation(j1, "j1", "s1", "team-a", EngineFixture.middleMarks(),
                new Feedback(Map.of("idea", "The idea is original and useful."), "The demo works on every screen we tried.",
                        "The README should explain how to start the server.", Map.of())));
        assertTrue(receipt.accepted(), receipt.reason());
    }

    @AfterEach
    void tearDown() throws Exception {
        f.close();
    }

    private void close() {
        assertTrue(f.command("close-round", Map.of("roundId", "R1")).ok());
    }

    private CommandResult approve(String hash) {
        return f.command("approve-digest", Map.of("roundId", "R1", "teamId", "team-a", "digestHash", hash));
    }

    private String drafted() {
        f.engine.noteDigestDraft("R1", "team-a", sentences, f.engine.recordSize());
        return DigestBook.fingerprint("R1", "team-a", sentences);
    }

    @Test
    void theCommentsGetNeutralIdsAndNoJudgeId() {
        close();
        Map<String, String> comments = f.engine.digestComments("R1", "team-a");
        assertEquals(Map.of("c1", "The idea is original and useful.", "c2", "The demo works on every screen we tried.",
                "c3", "The README should explain how to start the server."), comments);
        assertFalse(comments.toString().contains("j1"), "a prompt never carries a judge's id (T72)");
        assertEquals(Map.of(), f.engine.digestComments("R1", "team-b"));
    }

    @Test
    void commentsAreReadOnlyAfterTheCloseOfAKnownRoundAndTeam() {
        assertEquals("unknown round R9", f.command("digest", Map.of("roundId", "R9", "teamId", "team-a")).message());
        assertEquals("unknown team team-z", f.command("digest", Map.of("roundId", "R1", "teamId", "team-z")).message());
        assertEquals("round R1 is still open: comments are read after the close",
                f.command("digest", Map.of("roundId", "R1", "teamId", "team-a")).message());
        close();
        CommandResult ok = f.command("digest", Map.of("roundId", "R1", "teamId", "team-a"));
        assertTrue(ok.ok(), ok.message());
        assertEquals(Map.of("roundId", "R1", "teamId", "team-a"), ok.data());
    }

    @Test
    void theApprovalIsASignedRecordWithTheFingerprintAndTheTextStaysOutOfIt() throws Exception {
        close();
        String hash = drafted();
        CommandResult approved = approve(hash);
        assertTrue(approved.ok(), approved.message());
        Journal.Entry entry = f.journal.entries().get(f.journal.size() - 1);
        assertEquals("digest-approved", entry.type());
        assertEquals(hash, entry.payload().get("digestHash"));
        assertEquals("approve-digest", ((Map<?, ?>) entry.payload().get("command")).get("name"));
        assertFalse(Files.readString(dir.resolve("journal.jsonl"), StandardCharsets.UTF_8).contains("The demo works."),
                "the record holds the fingerprint, never the words (T26)");
        assertEquals(sentences, f.digestBook.approved("R1", "team-a").orElseThrow());
        assertEquals("the digest of team team-a in round R1 was already approved", approve(hash).message());
    }

    @Test
    void onlyTheLastDraftOfTheseCommentsCanBeApproved() {
        close();
        assertEquals("ask for a digest of team team-a in round R1 first", approve("a".repeat(64)).message());
        drafted();
        assertEquals("that is not the fingerprint of the last digest of team team-a", approve("a".repeat(64)).message());
        assertEquals("give the digest's fingerprint (64 letters and digits)", approve("not-a-hash").message());
        f.engine.noteDigestDraft("R1", "team-a", List.of(), f.engine.recordSize());
        assertEquals("that digest has no sentence left to approve", approve(DigestBook.fingerprint("R1", "team-a", List.of())).message());
    }

    @Test
    void aDraftMadeBeforeAnotherEvaluationOfTheTeamIsStale() {
        String hash = DigestBook.fingerprint("R1", "team-a", sentences);
        f.engine.noteDigestDraft("R1", "team-a", sentences, f.engine.recordSize());
        assertTrue(f.engine.submit(f.evaluation(j2, "j2", "s2", "team-a", EngineFixture.middleMarks(), EngineFixture.goodWords()))
                .accepted());
        close();
        assertEquals("the comments changed after that digest; ask for it again", approve(hash).message());
    }

    @Test
    void anApprovalSurvivesARestart() throws Exception {
        close();
        String hash = drafted();
        assertTrue(approve(hash).ok());
        f.restart();
        assertEquals(sentences, f.digestBook.approved("R1", "team-a").orElseThrow());
        f.engine.noteDigestDraft("R1", "team-a", sentences, f.engine.recordSize());
        assertEquals("the digest of team team-a in round R1 was already approved", approve(hash).message());
    }

    @Test
    void aDigestFileWhoseTextDoesNotMatchItsFingerprintStopsTheStart() throws Exception {
        close();
        assertTrue(approve(drafted()).ok());
        f.close();
        Path file = dir.resolve("digests.jsonl");
        Files.writeString(file, Files.readString(file, StandardCharsets.UTF_8).replace("The demo works.", "The best team."),
                StandardCharsets.UTF_8);
        IllegalStateException e = org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, () -> DigestBook.open(file));
        assertEquals("the digest of team team-a in round R1 does not match its fingerprint", e.getMessage());
    }
}
