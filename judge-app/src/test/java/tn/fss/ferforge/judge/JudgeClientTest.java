package tn.fss.ferforge.judge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import tn.fss.ferforge.common.crypto.ClientIdentity;
import tn.fss.ferforge.common.crypto.Ed25519Keys;
import tn.fss.ferforge.common.dto.Feedback;
import tn.fss.ferforge.common.dto.Receipt;
import tn.fss.ferforge.common.dto.RoundView;
import tn.fss.ferforge.common.dto.SignedScore;
import tn.fss.ferforge.common.dto.TeamView;
import tn.fss.ferforge.common.score.ScorePayload;

/** F5, F18 and threat model T33: receipts, the pinned server key, and the round view kept between sends. */
class JudgeClientTest {

    private final FakeScoreService server = new FakeScoreService();
    private final ClientIdentity identity = ClientIdentity.inMemory();
    private final AtomicLong nanos = new AtomicLong(5_000_000_000L);
    private final JudgeClient client = new JudgeClient(server, identity, nanos::get);

    @Test
    void aReceiptSignedByTheServerVerifiesAndAForgedOneDoesNot() {
        var server = Ed25519Keys.generate();
        byte[] signature = Ed25519Keys.sign(server.getPrivate(), Receipt.signedBytes("s-1", 4, "abcd"));
        Receipt good = new Receipt("s-1", true, "", 4, "abcd", 1, signature);
        Receipt movedPosition = new Receipt("s-1", true, "", 5, "abcd", 1, signature);
        String serverKey = Ed25519Keys.encodePublic(server.getPublic());
        assertTrue(JudgeClient.receiptIsGenuine(good, serverKey));
        assertFalse(JudgeClient.receiptIsGenuine(movedPosition, serverKey));
        assertFalse(JudgeClient.receiptIsGenuine(Receipt.rejected("s-1", "round closed"), serverKey));
    }

    @Test
    void enrollingPinsTheServerKey() throws Exception {
        assertTrue(client.enroll("GOOD-CODE").accepted());
        assertEquals(server.key(), client.pinnedServerKey());
        assertEquals("judge-1", identity.id().orElseThrow());
        assertFalse(new JudgeClient(server, ClientIdentity.inMemory(), nanos::get).enroll("BAD-CODE").accepted());
    }

    @Test
    void aRoundFromAnotherServerKeyIsRefused() throws Exception {
        client.enroll("GOOD-CODE");
        server.round = new RoundView("R1", server.round.teams(), true, 600_000, "nonce-1",
                Ed25519Keys.encodePublic(Ed25519Keys.generate().getPublic()), null);
        assertEquals("the server's key changed since you enrolled; ask the organizer before you send anything",
                assertThrows(JudgeClient.ServerKeyChanged.class, client::refreshRound).getMessage());
    }

    @Test
    void aJudgeEnrolledBeforeKeysWerePinnedPinsTheFirstKeyItSees() throws Exception {
        identity.rememberId("judge-1");
        client.refreshRound();
        assertEquals(server.key(), client.pinnedServerKey());
    }

    @Test
    void theRoundViewIsKeptBetweenSendsSoASendIsOneCall() throws Exception {
        client.enroll("GOOD-CODE");
        int roundCallsBefore = server.roundCalls;
        JudgeClient.SendResult first = client.send("team-a", Map.of("idea", 20), Feedback.none());
        JudgeClient.SendResult second = client.send("team-b", Map.of("idea", 20), Feedback.none());
        assertTrue(first.receiptVerified());
        assertTrue(second.receiptVerified());
        assertEquals(roundCallsBefore, server.roundCalls, "two sends and no round fetch: the enrollment's view is kept");
        assertEquals(2, server.submitted.size());
        server.failuresLeft = 1; // a round fetch would fail now; the kept view is used instead
        assertEquals("nonce-1", client.sign("team-a", Map.of("idea", 20), Feedback.none()).nonce());
    }

    @Test
    void aRefusalSayingTheRoundChangedFetchesTheRoundAgain() throws Exception {
        client.enroll("GOOD-CODE");
        client.round();
        server.round = new RoundView("R2", List.of(new TeamView("team-a", "Team A")), true, 300_000, "nonce-2", server.key(), null);
        server.refusal = "wrong round";
        assertFalse(client.send("team-a", Map.of("idea", 20), Feedback.none()).receipt().accepted());
        assertEquals("R2", client.round().roundId());
        server.refusal = null;
        SignedScore next = client.sign("team-a", Map.of("idea", 20), Feedback.none());
        assertEquals("nonce-2", next.nonce());
        assertTrue(ScorePayload.verify(next, identity.publicKeyBase64()));
    }

    @Test
    void anotherRefusalKeepsTheRoundView() throws Exception {
        client.enroll("GOOD-CODE");
        client.round();
        server.round = new RoundView("R2", server.round.teams(), true, 300_000, "nonce-2", server.key(), null);
        server.refusal = "this judge already evaluated this team in this round";
        client.send("team-a", Map.of("idea", 20), Feedback.none());
        assertEquals("R1", client.round().roundId());
    }

    @Test
    void aReceiptForgedWithAnotherKeyOrForAnotherEvaluationDoesNotVerify() throws Exception {
        client.enroll("GOOD-CODE");
        server.forgeReceipts = true;
        assertFalse(client.send("team-a", Map.of("idea", 20), Feedback.none()).receiptVerified());
        server.forgeReceipts = false;
        Receipt real = server.submit("main", client.sign("team-b", Map.of("idea", 20), Feedback.none()));
        assertTrue(client.verifies(real, real.scoreId()));
        assertFalse(client.verifies(real, "another-id"));
    }

    @Test
    void timeLeftCountsDownOnTheMonotonicClock() throws Exception {
        client.enroll("GOOD-CODE");
        assertEquals("R1", client.refreshRound().roundId());
        assertEquals(600_000, client.remainingMillis());
        nanos.addAndGet(100_000_000_000L); // 100 s later
        assertEquals(500_000, client.remainingMillis());
        nanos.addAndGet(600_000_000_000L);
        assertEquals(0, client.remainingMillis());
        server.round = new RoundView("R1", server.round.teams(), false, 0, "nonce-1", server.key(), null);
        client.refreshRound();
        assertEquals(0, client.remainingMillis());
    }

    @Test
    void signingNeedsAnEnrolledJudge() {
        assertEquals("enroll first",
                assertThrows(IllegalStateException.class, () -> client.sign("team-a", Map.of(), Feedback.none())).getMessage());
        assertEquals("enroll first", assertThrows(IllegalStateException.class, client::pinnedServerKey).getMessage());
    }

    @Test
    void aSendMeasuresHowLongTheCallTook() throws Exception {
        client.enroll("GOOD-CODE");
        server.onSubmit = () -> nanos.addAndGet(7_000_000L); // the call takes 7 ms
        assertEquals(7, client.send("team-a", Map.of("idea", 20), Feedback.none()).roundTripMillis());
    }

    @Test
    void aClientCanWorkOverAServiceAlreadyInHand() throws Exception {
        JudgeClient other = JudgeClient.over(server, ClientIdentity.inMemory());
        assertTrue(other.enroll("GOOD-CODE").accepted());
        assertTrue(other.send("team-b", Map.of("idea", 20), Feedback.none()).receiptVerified());
    }
}
