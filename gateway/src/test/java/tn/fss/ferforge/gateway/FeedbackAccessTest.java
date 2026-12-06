package tn.fss.ferforge.gateway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tn.fss.ferforge.common.crypto.Ed25519Keys;

/** Who reads which comments (ADR 0012, 0018; threat model T61 to T63). */
class FeedbackAccessTest {

    private final RecordFixture f = new RecordFixture();
    private final Challenges challenges = new Challenges(() -> 1);

    @BeforeEach
    void aClosedRoundAndAnOpenOne() {
        f.reviewer("rev-1", "team-01");
        f.reviewer("rev-2", "team-02");
        f.reviewer("rev-3", "team-03");
        f.reviewer("judge-1", "");
        f.score("s-a", "rev-2", "R1", "team-01", "about team one, a");
        f.score("s-b", "rev-3", "R1", "team-01", "about team one, b");
        f.score("s-c", "rev-1", "R1", "team-02", "about team two");
        f.score("s-d", "rev-2", "R2", "team-01", "words of the open round");
    }

    private static WebInput.FeedbackRequest signed(RecordFixture f, String judgeId, String signer, String challenge) {
        return new WebInput.FeedbackRequest(judgeId, challenge,
                Ed25519Keys.sign(f.keys.get(signer).getPrivate(), FeedbackAccess.signedBytes(judgeId, challenge)));
    }

    private String challenge() {
        return challenges.issue().orElseThrow();
    }

    private FeedbackAccess.Answer read(WebInput.FeedbackRequest request) {
        return FeedbackAccess.read(request, f.snapshot(), challenges, "R1"::equals);
    }

    private static List<Object> works(FeedbackAccess.Answer a) {
        return a.evaluations().stream().map(e -> e.get("works")).toList();
    }

    @Test
    void aReviewerReadsTheirOwnTeamsCommentsOfClosedRoundsOnly() {
        FeedbackAccess.Answer a = read(signed(f, "rev-1", "rev-1", challenge()));
        assertTrue(a.ok(), a.reason());
        assertEquals("team-01", a.teamId());
        assertEquals(Set.of("about team one, a", "about team one, b"), Set.copyOf(works(a)));
        assertEquals(2, a.evaluations().size());
    }

    @Test
    void commentsCarryNoTraceOfTheReviewer() {
        for (Map<String, Object> e : read(signed(f, "rev-1", "rev-1", challenge())).evaluations()) {
            assertEquals(Map.of("roundId", "R1", "marks", Map.of("subject", 25), "comments", Map.of("subject", "a comment on the subject"),
                    "works", e.get("works"), "improve", "improve the video a little", "bonus", Map.of()), e);
        }
    }

    @Test
    void theOrderDoesNotFollowTheArrival() {
        List<Object> order = works(read(signed(f, "rev-1", "rev-1", challenge())));
        RecordFixture other = new RecordFixture();
        other.reviewer("rev-1", "team-01");
        other.reviewer("rev-2", "team-02");
        other.score("s-b", "rev-2", "R1", "team-01", "about team one, b");
        other.score("s-a", "rev-2", "R1", "team-01", "about team one, a");
        assertEquals(order, works(FeedbackAccess.read(signed(other, "rev-1", "rev-1", challenge()), other.snapshot(), challenges, r -> true)),
                "the same words, arrived the other way round, come out in the same order");
    }

    @Test
    void anotherReviewersIdNeedsTheirKey() {
        FeedbackAccess.Answer a = read(signed(f, "rev-1", "rev-2", challenge()));
        assertFalse(a.ok());
        assertEquals(List.of(), a.evaluations());
        f.keys.put("ghost", Ed25519Keys.generate());
        assertFalse(read(signed(f, "ghost", "ghost", challenge())).ok());
    }

    @Test
    void aChallengeIsUsedUpEvenByARefusedRequest() {
        WebInput.FeedbackRequest request = signed(f, "rev-1", "rev-1", challenge());
        assertTrue(read(request).ok());
        assertTrue(read(request).reason().contains("challenge"));
        String c = challenge();
        assertFalse(read(signed(f, "rev-1", "rev-2", c)).ok());
        assertTrue(read(signed(f, "rev-1", "rev-1", c)).reason().contains("challenge"));
        assertTrue(read(signed(f, "rev-1", "rev-1", "made-up")).reason().contains("challenge"));
    }

    @Test
    void aJudgeWithNoTeamHasNoCommentsToRead() {
        assertTrue(read(signed(f, "judge-1", "judge-1", challenge())).reason().contains("no team"));
    }

    @Test
    void aTeamReadsItsApprovedDigestsOfClosedRoundsOnly() {
        f.digest("R1", "team-01", true, "The demo works.", "The README needs setup steps.");
        f.digest("R1", "team-02", true, "Another team's digest.");
        f.digest("R2", "team-01", true, "A digest of the open round.");
        FeedbackAccess.Answer a = read(signed(f, "rev-1", "rev-1", challenge()));
        assertEquals(List.of(Map.of("roundId", "R1", "sentences", List.of("The demo works.", "The README needs setup steps."))),
                a.digests());
    }

    @Test
    void aDigestThatIsNotApprovedOrWhoseTextWasChangedIsNeverShown() {
        f.digest("R1", "team-01", false, "A draft nobody approved.");
        assertEquals(List.of(), read(signed(f, "rev-1", "rev-1", challenge())).digests());
        f.digest("R1", "team-01", true, "The demo works.");
        f.digests.set(f.digests.size() - 1, f.digests.get(f.digests.size() - 1).replace("The demo works.", "The best team."));
        assertEquals(List.of(), read(signed(f, "rev-1", "rev-1", challenge())).digests(), "the text must match the approved fingerprint (T74)");
        f.digests.add("not json");
        assertEquals(List.of(), read(signed(f, "rev-1", "rev-1", challenge())).digests());
    }
}
