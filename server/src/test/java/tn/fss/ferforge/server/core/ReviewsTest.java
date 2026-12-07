package tn.fss.ferforge.server.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.security.KeyPair;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tn.fss.ferforge.common.crypto.Ed25519Keys;
import tn.fss.ferforge.common.dto.CommandResult;
import tn.fss.ferforge.common.json.CanonicalJson;
import tn.fss.ferforge.common.score.CommandPayload;

/**
 * Who reviewed whom, for the organizer only: to grade a peer review (each reviewer, their own team,
 * the teams they scored, their marks and words) or to read a jury's work. Only the organizer's key
 * gets it; an ended event's reviews are set aside with it.
 */
class ReviewsTest {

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

    private List<Map<String, Object>> lines(CommandResult r) {
        return new java.util.TreeMap<>(r.data()).values().stream().map(CanonicalJson::read).toList(); // the keys review:0001... give the order
    }

    @Test
    void theOrganizerSeesEachReviewerTheirTeamAndWhatTheyWrote() {
        KeyPair b = f.enroll("rev-b", f.issueWithOwnTeam("rev-b", "team-b"));
        KeyPair a = f.enroll("rev-a", f.issueWithOwnTeam("rev-a", "team-a"));
        f.openRound("R1", 600);
        assertTrue(f.engine.submit(f.evaluation(b, "rev-b", "s1", "team-a", EngineFixture.middleMarks(), EngineFixture.goodWords())).accepted());
        assertTrue(f.engine.submit(f.evaluation(a, "rev-a", "s2", "team-c", EngineFixture.middleMarks(), EngineFixture.goodWords())).accepted());
        assertTrue(f.engine.submit(f.evaluation(a, "rev-a", "s3", "team-b", EngineFixture.middleMarks(), EngineFixture.goodWords())).accepted());

        CommandResult r = f.command("reviews", Map.of());
        assertTrue(r.ok(), r.message());
        List<Map<String, Object>> lines = lines(r);
        assertEquals(List.of("rev-a/team-b", "rev-a/team-c", "rev-b/team-a"),
                lines.stream().map(l -> l.get("reviewer") + "/" + l.get("team")).toList(), "by reviewer, then team");
        Map<String, Object> first = lines.get(0);
        assertEquals("team-a", first.get("ownTeam"));
        assertEquals("Team A", first.get("ownTeamName"));
        assertEquals("Team B", first.get("teamName"));
        assertEquals("R1", first.get("round"));
        assertEquals(35, ((Number) first.get("totalTenths")).intValue());
        assertEquals(EngineFixture.goodWords().works(), first.get("works"));
        assertEquals(EngineFixture.goodWords().improve(), first.get("improve"));
    }

    @Test
    void onlyTheOrganizersKeyGetsIt() {
        KeyPair stranger = Ed25519Keys.generate();
        CommandResult r = f.engine.run(CommandPayload.sign(stranger.getPrivate(), "reviews", Map.of(), 999));
        assertFalse(r.ok());
        assertEquals("bad signature", r.message());
    }

    @Test
    void anEndedEventsReviewsLeaveWithIt() {
        KeyPair b = f.enroll("rev-b", f.issueWithOwnTeam("rev-b", "team-b"));
        f.openRound("R1", 600);
        assertTrue(f.engine.submit(f.evaluation(b, "rev-b", "s1", "team-a", EngineFixture.middleMarks(), EngineFixture.goodWords())).accepted());
        assertTrue(f.command("close-round", Map.of("roundId", "R1")).ok());
        assertTrue(f.command("end-event", Map.of("reason", "graded")).ok());
        assertTrue(f.command("create-event", Map.of("eventId", "e2", "title", "Next", "teams", EngineFixture.teams(),
                "grid", EngineFixture.peerGrid())).ok());
        assertEquals("0 evaluations in this event", f.command("reviews", Map.of()).message());
    }
}
