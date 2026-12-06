package tn.fss.ferforge.server.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.security.KeyPair;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tn.fss.ferforge.common.dto.Feedback;
import tn.fss.ferforge.common.dto.Receipt;
import tn.fss.ferforge.server.fairness.FairnessInput;

/** Design F12, F13 and threat model T57: the analysis request is built from the record alone. */
class FairnessInputTest {

    @TempDir
    Path dir;

    private EngineFixture f;
    private KeyPair r1;
    private KeyPair j1;

    @BeforeEach
    void setUp() throws Exception {
        f = new EngineFixture(dir).organizer().event(EngineFixture.peerGrid());
        r1 = f.enroll("r1", f.issueWithOwnTeam("r1", "team-a"));
        j1 = f.judge("j1");
    }

    @AfterEach
    void tearDown() throws Exception {
        f.close();
    }

    private void send(KeyPair keys, String judge, String team, Map<String, Integer> marks, Feedback words) {
        Receipt receipt = f.engine.submit(f.evaluation(keys, judge, judge + "-" + team + "-" + f.engine.roundView().roundId(), team, marks, words));
        assertTrue(receipt.accepted(), receipt.reason());
    }

    private void send(KeyPair keys, String judge, String team) {
        send(keys, judge, team, EngineFixture.middleMarks(), EngineFixture.goodWords());
    }

    private Map<String, Object> input(String roundId) {
        return FairnessInput.of(f.journal.entries(), roundId, 500);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> list(Map<String, Object> input, String field) {
        return (List<Map<String, Object>>) input.get(field);
    }

    private static Map<String, Object> pair(String judge, String team) {
        return Map.of("judgeId", judge, "teamId", team);
    }

    @Test
    void everyFieldOfTheRequestComesFromTheRecord() {
        f.openRound("R1", 600);
        Feedback withBonus = new Feedback(Map.of(), EngineFixture.goodWords().works(), EngineFixture.goodWords().improve(),
                Map.of("extra", "It also runs on a phone."));
        send(j1, "j1", "team-a", EngineFixture.middleMarks(), withBonus);
        f.clock.advanceSeconds(90);
        send(j1, "j1", "team-b");
        Map<String, Object> input = input("R1");
        assertEquals(Set.of("roundId", "criteria", "teams", "evaluations", "assigned", "bootstrapRuns", "seed"), input.keySet());
        assertEquals("R1", input.get("roundId"));
        assertEquals(500, input.get("bootstrapRuns"));
        assertEquals(List.of(Map.of("id", "idea", "maxTenths", 30), Map.of("id", "code", "maxTenths", 20)), input.get("criteria"));
        // the deadline point goes to the teams on time, team-c was late
        assertEquals(List.of(Map.of("id", "team-a", "extraTenths", 10), Map.of("id", "team-b", "extraTenths", 10),
                Map.of("id", "team-c", "extraTenths", 0)), input.get("teams"));
        Map<String, Object> first = list(input, "evaluations").get(0);
        assertEquals("j1", first.get("judgeId"));
        assertEquals("team-a", first.get("teamId"));
        assertEquals(45, first.get("totalTenths"), "20 + 15 and one bonus box of 10, as the ranking counts it");
        assertEquals(List.of(Map.of("criterionId", "idea", "tenths", 20), Map.of("criterionId", "code", "tenths", 15)), first.get("marks"));
        assertEquals(-1L, first.get("gapMillis"), "nobody knows when a judge starts the first one");
        assertEquals(90_000L, list(input, "evaluations").get(1).get("gapMillis"));
        assertEquals(35, list(input, "evaluations").get(1).get("totalTenths"));
    }

    @Test
    void withoutAPlanEveryJudgeOwesEveryTeamButTheirOwn() {
        f.openRound("R1", 600);
        assertEquals(Set.of(pair("r1", "team-b"), pair("r1", "team-c"), pair("j1", "team-a"), pair("j1", "team-b"), pair("j1", "team-c")),
                Set.copyOf(list(input("R1"), "assigned")));
    }

    @Test
    void withAPlanTheOwedEvaluationsAreThePlans() {
        assertTrue(f.command("open-round", Map.of("roundId", "R1", "durationSeconds", 600, "reviewersPerTeam", 1,
                "teams", List.of("team-a"))).ok());
        assertEquals(List.of(pair("j1", "team-a")), input("R1").get("assigned"));
    }

    @Test
    void anotherRoundsScoresAndLaterJudgesStayOut() {
        f.openRound("R1", 600);
        send(j1, "j1", "team-a");
        assertTrue(f.command("close-round", Map.of("roundId", "R1")).ok());
        Map<String, Object> before = input("R1");
        f.openRound("R2", 600);
        f.judge("j2");
        f.clock.advanceSeconds(30);
        send(r1, "r1", "team-b");
        send(j1, "j1", "team-a");
        assertEquals(before, input("R1"), "the same round gives the same request, whatever came after it");
        assertEquals(2, list(input("R2"), "evaluations").size());
        assertEquals(-1L, list(input("R2"), "evaluations").get(1).get("gapMillis"), "a gap never crosses rounds");
        assertTrue(list(input("R2"), "assigned").contains(pair("j2", "team-a")));
    }

    @Test
    void theSeedComesFromTheRoundsLastRecordAndSurvivesARestart() throws Exception {
        f.openRound("R1", 600);
        long empty = (Long) input("R1").get("seed");
        send(j1, "j1", "team-a");
        long one = (Long) input("R1").get("seed");
        assertNotEquals(empty, one);
        assertTrue(empty >= 0 && one >= 0);
        Journal.Entry score = f.journal.entries().get(f.journal.size() - 1);
        assertEquals(Long.parseUnsignedLong(score.hash().substring(0, 16), 16) >>> 1, one, "anyone can compute it");
        Map<String, Object> before = input("R1");
        f.restart();
        assertEquals(before, input("R1"));
    }

    @Test
    void aClockSetBackGivesNoNegativeGap() {
        f.openRound("R1", 600);
        send(j1, "j1", "team-a");
        f.clock.changeSystemDateByHours(-1);
        send(j1, "j1", "team-b");
        assertEquals(-1L, list(input("R1"), "evaluations").get(1).get("gapMillis"));
    }

    @Test
    void anUnknownRoundIsRefused() {
        assertEquals("no round R9", assertThrows(IllegalArgumentException.class, () -> input("R9")).getMessage());
    }
}
