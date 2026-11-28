package tn.fss.ferforge.server.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.SecureRandom;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tn.fss.ferforge.common.crypto.Ed25519Keys;
import tn.fss.ferforge.common.dto.EnrollResult;

/** F2 and threat model T3, T23 (ASVS v5.0.0-6.4.1, 6.5.1 to 6.5.3, 6.6.3): one-time codes and keys. */
class EnrollmentTest {

    @TempDir
    Path dir;

    private EngineFixture f;

    @BeforeEach
    void setUp() throws Exception {
        f = new EngineFixture(dir).organizer().event(EngineFixture.peerGrid());
    }

    @AfterEach
    void tearDown() throws Exception {
        f.close();
    }

    private EnrollResult enroll(String code, KeyPair keys, String host) {
        return f.engine.enrollJudge(code, EngineFixture.pub(keys), host);
    }

    @Test
    void codesAreLongRandomAndGroupedInFours() {
        String code = Codes.newCode(new SecureRandom());
        assertTrue(code.matches("[" + Codes.ALPHABET + "]{4}(-[" + Codes.ALPHABET + "]{4}){5}"), code.length() + " characters");
        assertTrue(Codes.LENGTH * (Math.log(Codes.ALPHABET.length()) / Math.log(2)) >= 112,
                "a code must carry at least 112 bits to be stored as a plain fingerprint (ASVS v5.0.0-6.5.2)");
    }

    @Test
    void theRecordKeepsOnlyAFingerprintOfEachCode() throws Exception {
        String code = f.issue("judge-1").get("judge-1");
        String record = Files.readString(dir.resolve("journal.jsonl"), StandardCharsets.UTF_8);
        assertFalse(record.contains(code));
        assertFalse(record.contains(code.replace("-", "")));
        assertTrue(record.contains(Codes.hash(code)));
    }

    @Test
    void aCodeBindsTheFirstKeyOnly() {
        String code = f.issue("judge-1").get("judge-1");
        assertTrue(enroll(code, Ed25519Keys.generate(), "a").accepted());
        assertEquals("unknown or used code", enroll(code, Ed25519Keys.generate(), "a").reason());
    }

    @Test
    void theSameKeyMayAskAgainWhenTheAnswerWasLost() {
        String code = f.issue("judge-1").get("judge-1");
        KeyPair keys = Ed25519Keys.generate();
        assertTrue(enroll(code, keys, "a").accepted());
        int size = f.journal.size();
        EnrollResult again = enroll(code, keys, "a");
        assertTrue(again.accepted());
        assertEquals("judge-1", again.judgeId());
        assertEquals(size, f.journal.size());
    }

    @Test
    void caseDashesAndSpacesDoNotMatter() {
        String code = f.issue("judge-1").get("judge-1");
        String typed = " " + code.replace("-", " ").toLowerCase(Locale.ROOT) + " ";
        assertTrue(enroll(typed, Ed25519Keys.generate(), "a").accepted());
    }

    @Test
    void aRevokedCodeNoLongerWorks() {
        String code = f.issue("judge-1").get("judge-1");
        assertTrue(f.command("revoke-code", Map.of("judgeId", "judge-1")).ok());
        assertEquals("unknown or used code", enroll(code, Ed25519Keys.generate(), "a").reason());
        assertEquals("judge judge-1 has no unused code", f.command("revoke-code", Map.of("judgeId", "judge-1")).message());
    }

    @Test
    void anExpiredCodeIsRefused() {
        String code = f.command("issue-codes", Map.of("judges", List.of(Map.of("judgeId", "judge-1")), "validityHours", 1))
                .data().get("judge-1");
        f.clock.advanceSeconds(3_601);
        assertEquals("code expired", enroll(code, Ed25519Keys.generate(), "a").reason());
    }

    @Test
    void tooManyFailedAttemptsFromOneAddressAreStopped() {
        String code = f.issue("judge-1").get("judge-1");
        for (int i = 0; i < Enrollment.MAX_FAILED_PER_MINUTE; i++) {
            assertEquals("unknown or used code", enroll("WRONG-" + i, Ed25519Keys.generate(), "host-a").reason());
        }
        assertEquals("too many failed attempts; wait a minute", enroll(code, Ed25519Keys.generate(), "host-a").reason());
        f.clock.advanceSeconds(60);
        assertTrue(enroll(code, Ed25519Keys.generate(), "host-a").accepted());
    }

    @Test
    void failuresFromOneAddressDoNotBlockAnother() {
        String code = f.issue("judge-1").get("judge-1");
        for (int i = 0; i < Enrollment.MAX_FAILED_PER_MINUTE; i++) {
            enroll("WRONG-" + i, Ed25519Keys.generate(), "host-a");
        }
        assertTrue(enroll(code, Ed25519Keys.generate(), "host-b").accepted());
    }

    @Test
    void missingValuesAreRefusedCleanlyAndTheCodeStaysUsable() {
        String code = f.issue("judge-1").get("judge-1");
        assertEquals("unknown or used code", f.engine.enrollJudge(null, "x", "a").reason());
        assertEquals("invalid public key", f.engine.enrollJudge(code, null, "a").reason());
        assertEquals("invalid public key", f.engine.enrollJudge(code, "not-a-key", "a").reason());
        assertTrue(enroll(code, Ed25519Keys.generate(), "a").accepted());
    }

    @Test
    void aJudgeWithACodeOrAKeyCannotGetAnotherCode() {
        f.judge("judge-1");
        f.issue("judge-2");
        assertEquals("judge judge-1 already has a code or is enrolled",
                f.command("issue-codes", Map.of("judges", List.of(Map.of("judgeId", "judge-1")))).message());
        assertEquals("judge judge-2 already has a code or is enrolled",
                f.command("issue-codes", Map.of("judges", List.of(Map.of("judgeId", "judge-2")))).message());
    }

    @Test
    void anUnknownOwnTeamIsRefused() {
        assertEquals("unknown team team-z", f.command("issue-codes",
                Map.of("judges", List.of(Map.of("judgeId", "judge-1", "ownTeam", "team-z")))).message());
    }

    @Test
    void enrollmentSurvivesARestart() throws Exception {
        KeyPair keys = f.judge("judge-1");
        f.restart();
        f.openRound("R1", 600);
        assertTrue(f.engine.submit(f.evaluation(keys, "judge-1", "s-1", "team-a", EngineFixture.middleMarks(),
                EngineFixture.goodWords())).accepted());
    }

    // ------------------------------------------------------------------ cases mutation testing found untested

    @Test
    void everyKindOfFailedAttemptCountsTowardTheLimit() {
        String used = f.issue("judge-1").get("judge-1");
        assertTrue(enroll(used, Ed25519Keys.generate(), "first").accepted());
        String expiring = f.command("issue-codes", Map.of("judges", List.of(Map.of("judgeId", "judge-2")), "validityHours", 1))
                .data().get("judge-2");
        String fresh = f.issue("judge-3").get("judge-3");
        f.clock.advanceSeconds(3_601);
        for (int i = 0; i < 4; i++) { // a wrong organizer code
            assertEquals("unknown or used code",
                    f.engine.enrollOrganizer("WRONG-ORGA-" + i, EngineFixture.pub(Ed25519Keys.generate()), "host-a").reason());
        }
        for (int i = 0; i < 3; i++) { // a code another key already used
            assertEquals("unknown or used code", enroll(used, Ed25519Keys.generate(), "host-a").reason());
        }
        for (int i = 0; i < 3; i++) { // an expired code
            assertEquals("code expired", enroll(expiring, Ed25519Keys.generate(), "host-a").reason());
        }
        assertEquals("too many failed attempts; wait a minute", enroll(fresh, Ed25519Keys.generate(), "host-a").reason());
    }

    @Test
    void aCodeStillWorksAtItsExactExpiryAndNotOneSecondLater() {
        Map<String, String> codes = f.command("issue-codes", Map.of("judges",
                List.of(Map.of("judgeId", "judge-1"), Map.of("judgeId", "judge-2")), "validityHours", 1)).data();
        f.clock.advanceSeconds(3_600);
        assertTrue(enroll(codes.get("judge-1"), Ed25519Keys.generate(), "a").accepted());
        f.clock.advanceSeconds(1);
        assertEquals("code expired", enroll(codes.get("judge-2"), Ed25519Keys.generate(), "a").reason());
    }

    @Test
    void aRevokedOrExpiredCodeCanBeReplacedButALiveOneCannot() {
        f.issue("judge-1");
        assertTrue(f.command("revoke-code", Map.of("judgeId", "judge-1")).ok());
        assertTrue(f.command("issue-codes", Map.of("judges", List.of(Map.of("judgeId", "judge-1")))).ok());
        f.command("issue-codes", Map.of("judges", List.of(Map.of("judgeId", "judge-2")), "validityHours", 1));
        f.clock.advanceSeconds(3_600);
        assertEquals("judge judge-2 already has a code or is enrolled",
                f.command("issue-codes", Map.of("judges", List.of(Map.of("judgeId", "judge-2")))).message());
        f.clock.advanceSeconds(1);
        assertTrue(f.command("issue-codes", Map.of("judges", List.of(Map.of("judgeId", "judge-2")))).ok());
    }

    @Test
    void failuresAreForgottenOnlyAfterAFullMinute() {
        String code = f.issue("judge-1").get("judge-1");
        f.clock.advanceSeconds(5); // the failures happen later than the clock's first reading
        for (int i = 0; i < Enrollment.MAX_FAILED_PER_MINUTE; i++) {
            enroll("WRONG-" + i, Ed25519Keys.generate(), "host-a");
        }
        f.clock.advanceSeconds(59);
        assertEquals("too many failed attempts; wait a minute", enroll(code, Ed25519Keys.generate(), "host-a").reason());
        f.clock.advanceSeconds(1);
        assertTrue(enroll(code, Ed25519Keys.generate(), "host-a").accepted());
    }

    @Test
    void aRevokedCodeStaysRevokedAfterARestart() throws Exception {
        String code = f.issue("judge-1").get("judge-1");
        assertTrue(f.command("revoke-code", Map.of("judgeId", "judge-1")).ok());
        f.restart();
        assertEquals("unknown or used code", enroll(code, Ed25519Keys.generate(), "a").reason());
    }

    // ------------------------------------------------------------------ a full table of failed attempts

    @Test
    void aFloodOfStaleAddressesDoesNotLiftALiveBlock() {
        String code = f.issue("judge-1").get("judge-1");
        for (int i = 0; i < Enrollment.MAX_TRACKED_ADDRESSES - 1; i++) {
            f.engine.enrollJudge("WRONG", "x", "stale-" + i);
        }
        f.clock.advanceSeconds(60); // exactly a minute: these addresses no longer count
        for (int i = 0; i < Enrollment.MAX_FAILED_PER_MINUTE; i++) {
            enroll("WRONG-" + i, Ed25519Keys.generate(), "attacker"); // the table is now full
        }
        f.engine.enrollJudge("WRONG", "x", "newcomer-1"); // makes room by dropping the stale addresses only
        f.engine.enrollJudge("WRONG", "x", "newcomer-2");
        assertEquals("too many failed attempts; wait a minute", enroll(code, Ed25519Keys.generate(), "attacker").reason());
    }

    @Test
    void theTableOfFailedAttemptsIsEmptiedOnlyWhenEveryAddressInItIsLive() {
        Enrollment enrollment = new Enrollment(new RecordWriter(f.journal, f.clock), f.clock, Codes.hash("UNUSED-CODE"));
        for (int i = 0; i < Enrollment.MAX_TRACKED_ADDRESSES; i++) {
            enrollment.enrollJudge("WRONG", "x", "live-" + i);
        }
        assertEquals(Enrollment.MAX_TRACKED_ADDRESSES, enrollment.trackedAddresses());
        enrollment.enrollJudge("WRONG", "x", "one-more");
        assertEquals(1, enrollment.trackedAddresses()); // memory wins: the table starts again with the newcomer
    }
}
