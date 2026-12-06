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
import tn.fss.ferforge.common.dto.CommandResult;
import tn.fss.ferforge.common.dto.Receipt;

/**
 * Design F9 and threat model T58, T59: a round opened with k reviewers per team gets a connected
 * plan, written to the record; a judge may only evaluate the teams the plan gives them, also after
 * a restart; a plan that cannot be made leaves the round closed and the record unchanged.
 */
class AssignedRoundTest {

    @TempDir
    Path dir;

    private EngineFixture f;
    private KeyPair j1;
    private KeyPair j3;

    @BeforeEach
    void setUp() throws Exception {
        f = new EngineFixture(dir).organizer().event(EngineFixture.juryGrid());
        Map<String, String> codes = f.issue("j1", "j2", "j3");
        j1 = f.enroll("j1", codes.get("j1"));
        f.enroll("j2", codes.get("j2"));
        j3 = f.enroll("j3", codes.get("j3"));
    }

    @AfterEach
    void tearDown() throws Exception {
        f.close();
    }

    private CommandResult openWithPlan(int k) {
        return f.command("open-round", Map.of("roundId", "R1", "durationSeconds", 600, "reviewersPerTeam", k));
    }

    private Receipt send(KeyPair keys, String judgeId, String scoreId, String team) {
        return f.engine.submit(f.evaluation(keys, judgeId, scoreId, team, Map.of("innovation", 50, "pitch", 50),
                EngineFixture.goodWords()));
    }

    @Test
    void thePlanIsRecordedAndOnlyAssignedTeamsCanBeEvaluated() {
        CommandResult opened = openWithPlan(2);
        assertTrue(opened.ok(), opened.message());
        assertEquals("connected, 2 reviewers per team", opened.data().get("design"));
        Journal.Entry entry = f.journal.entries().get(f.journal.size() - 1);
        assertEquals("round-opened", entry.type());
        // judges in id order, teams in event order: team-a -> j1, j2; team-b -> j1, j3; team-c -> j2, j3
        assertEquals(Map.of("j1", List.of("team-a", "team-b"), "j2", List.of("team-a", "team-c"), "j3", List.of("team-b", "team-c")),
                entry.payload().get("assignment"));
        assertTrue(send(j1, "j1", "s1", "team-a").accepted());
        Receipt refused = send(j1, "j1", "s2", "team-c");
        assertFalse(refused.accepted());
        assertEquals("this team is not assigned to this judge in this round", refused.reason());
    }

    @Test
    void progressAndStatusCountOnlyAssignedTeams() {
        assertTrue(openWithPlan(2).ok());
        assertTrue(send(j3, "j3", "s1", "team-c").accepted());
        CommandResult progress = f.command("progress", Map.of());
        assertEquals(Map.of("j1", "0/2", "j2", "0/2", "j3", "1/2"), progress.data());
        CommandResult status = f.command("status", Map.of());
        assertEquals("1", status.data().get("evaluations"));
        assertEquals("5", status.data().get("missing"));
    }

    @Test
    void theRestartKeepsThePlan() throws Exception {
        assertTrue(openWithPlan(2).ok());
        f.restart();
        assertEquals("this team is not assigned to this judge in this round", send(j1, "j1", "s2", "team-c").reason());
        assertTrue(send(j1, "j1", "s3", "team-b").accepted());
    }

    @Test
    void aJudgeEnrolledAfterThePlanOwesNothingAndIsRefused() {
        assertTrue(openWithPlan(2).ok());
        KeyPair late = f.enroll("j4", f.issue("j4").get("j4"));
        assertEquals("0/0", f.command("progress", Map.of()).data().get("j4"));
        assertEquals("this team is not assigned to this judge in this round", send(late, "j4", "s4", "team-a").reason());
    }

    @Test
    void anImpossiblePlanLeavesTheRoundClosedAndTheRecordUnchanged() {
        int before = f.journal.size();
        CommandResult refused = openWithPlan(4);
        assertFalse(refused.ok());
        assertEquals("reviewers per team must be from 1 to 3 (the enrolled judges)", refused.message());
        assertEquals(before, f.journal.size());
        assertFalse(f.engine.roundView().open());
        assertEquals("reviewers per team must be a whole number from 1 to 50",
                f.command("open-round", Map.of("roundId", "R1", "durationSeconds", 600, "reviewersPerTeam", "2")).message());
    }

    @Test
    void thePlanCommandShowsAPlanAndWritesNothing() {
        int before = f.journal.size();
        CommandResult plan = f.command("plan", Map.of("reviewersPerTeam", 2));
        assertTrue(plan.ok(), plan.message());
        assertEquals("team-a team-b", plan.data().get("j1"));
        assertEquals("connected, 2 reviewers per team", plan.data().get("design"));
        assertEquals(before, f.journal.size());
        assertEquals("unknown or repeated team team-x", f.command("plan", Map.of("reviewersPerTeam", 2, "teams", List.of("team-x"))).message());
    }

    @Test
    void withoutAPlanEveryJudgeReviewsEveryTeamAndTheDesignIsReported() {
        CommandResult opened = f.command("open-round", Map.of("roundId", "R1", "durationSeconds", 600));
        assertTrue(opened.ok());
        assertEquals("connected", opened.data().get("design"));
        assertFalse(f.journal.entries().get(f.journal.size() - 1).payload().containsKey("assignment"));
        assertTrue(send(j1, "j1", "s1", "team-c").accepted());
    }

    @Test
    void twoTeamsReviewingEachOtherAreReportedAsNotConnected() throws Exception {
        f.close();
        f = new EngineFixture(java.nio.file.Files.createDirectories(dir.resolve("peer"))).organizer().event(EngineFixture.juryGrid());
        f.enroll("r1", f.issueWithOwnTeam("r1", "team-a"));
        f.enroll("r2", f.issueWithOwnTeam("r2", "team-b"));
        CommandResult opened = f.command("open-round", Map.of("roundId", "R1", "durationSeconds", 600, "teams", List.of("team-a", "team-b")));
        assertTrue(opened.ok(), opened.message());
        assertEquals("not connected: 2 groups; the fairness analysis will show raw scores only", opened.data().get("design"));
    }

    @Test
    void beforeAnyJudgeEnrollsTheDesignIsUnknown() throws Exception {
        f.close();
        f = new EngineFixture(java.nio.file.Files.createDirectories(dir.resolve("empty"))).organizer().event(EngineFixture.juryGrid());
        assertEquals("no judges enrolled yet", f.command("open-round", Map.of("roundId", "R1", "durationSeconds", 600)).data().get("design"));
    }
}
