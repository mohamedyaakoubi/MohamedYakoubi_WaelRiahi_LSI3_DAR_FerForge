package tn.fss.ferforge.server.fairness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;

/**
 * The assignment planner (design F9, threat model T58): each team gets k reviewers, nobody reviews
 * their own team, loads stay even, and judges and teams form one connected group, so the fairness
 * model can compare judges' scales.
 */
class AssignmentPlannerTest {

    private static Map<String, String> judges(String... idsAndOwnTeams) {
        Map<String, String> judges = new LinkedHashMap<>();
        for (int i = 0; i < idsAndOwnTeams.length; i += 2) {
            judges.put(idsAndOwnTeams[i], idsAndOwnTeams[i + 1]);
        }
        return judges;
    }

    @Test
    void threeJudgesThreeTeamsTwoReviewersEach() {
        AssignmentPlanner.Plan plan = AssignmentPlanner.plan(List.of("t1", "t2", "t3"), judges("a", "", "b", "", "c", ""), 2);
        // worked by hand: t1 -> a, b; t2 -> c (least loaded) and a; t3 -> b, c; every judge reviews 2 teams
        assertEquals(Map.of("t1", List.of("a", "b"), "t2", List.of("a", "c"), "t3", List.of("b", "c")), plan.judgesByTeam());
        assertEquals(Map.of("a", List.of("t1", "t2"), "b", List.of("t1", "t3"), "c", List.of("t2", "t3")), plan.teamsByJudge());
        assertEquals(1, AssignmentPlanner.groups(plan.teamsByJudge(), List.of("t1", "t2", "t3")));
    }

    @Test
    void aReviewerNeverGetsTheirOwnTeam() {
        Map<String, String> reviewers = judges("r1", "t1", "r2", "t1", "r3", "t2", "r4", "t2", "r5", "t3", "r6", "t3", "r7", "t4", "r8", "t4");
        AssignmentPlanner.Plan plan = AssignmentPlanner.plan(List.of("t1", "t2", "t3", "t4"), reviewers, 3);
        check(plan, List.of("t1", "t2", "t3", "t4"), reviewers, 3);
    }

    @Test
    void tooFewEligibleReviewersIsRefusedNamingTheTeam() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> AssignmentPlanner.plan(List.of("t1", "t2"), judges("a", "t1", "b", "", "c", "t1"), 2));
        assertEquals("team t1 has only 1 possible reviewers (its own members left out), 2 asked", e.getMessage());
    }

    @Test
    void oneReviewerPerTeamCannotLinkSeveralTeams() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> AssignmentPlanner.plan(List.of("t1", "t2"), judges("a", "", "b", ""), 1));
        assertTrue(e.getMessage().contains("at least 2 reviewers per team"), e.getMessage());
    }

    @Test
    void oneTeamNeedsOnlyOneReviewer() {
        AssignmentPlanner.Plan plan = AssignmentPlanner.plan(List.of("t1"), judges("a", "", "b", ""), 1);
        assertEquals(Map.of("t1", List.of("a")), plan.judgesByTeam());
        assertEquals(List.of(), plan.teamsByJudge().get("b"));
    }

    @Test
    void anImpossibleConnectedPlanIsRefused() {
        // every reviewer of t1 belongs to t2 and the other way round: any plan splits in two groups
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> AssignmentPlanner.plan(List.of("t1", "t2"), judges("x", "t2", "y", "t2", "z", "t1", "w", "t1"), 2));
        assertTrue(e.getMessage().contains("connected"), e.getMessage());
    }

    @Test
    void theTeamWithFewestPossibleReviewersIsPlannedFirst() {
        // a and b belong to t2: if t1 went first and took them, t2 could never join the plan
        AssignmentPlanner.Plan plan = AssignmentPlanner.plan(List.of("t1", "t2"), judges("a", "t2", "b", "t2", "c", "", "d", ""), 2);
        assertEquals(List.of("c", "d"), plan.judgesByTeam().get("t2"));
        // t1's first reviewer is c, already in the plan, then a: the list keeps the judges' order
        assertEquals(List.of("a", "c"), plan.judgesByTeam().get("t1"));
        assertThrows(UnsupportedOperationException.class, () -> plan.teamsByJudge().get("a").add("t2"), "a plan cannot be changed");
    }

    @Test
    void badArgumentsAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> AssignmentPlanner.plan(List.of(), judges("a", ""), 1));
        assertThrows(IllegalArgumentException.class, () -> AssignmentPlanner.plan(List.of("t1"), judges(), 1));
        assertThrows(IllegalArgumentException.class, () -> AssignmentPlanner.plan(List.of("t1"), judges("a", ""), 0));
        assertThrows(IllegalArgumentException.class, () -> AssignmentPlanner.plan(List.of("t1"), judges("a", ""), 2));
        assertThrows(IllegalArgumentException.class, () -> AssignmentPlanner.plan(List.of("t1", "t1"), judges("a", "", "b", ""), 1));
    }

    @Test
    void groupsCountsSeparateParts() {
        Map<String, List<String>> split = Map.of("a", List.of("t1"), "b", List.of("t2"), "c", List.of());
        assertEquals(2, AssignmentPlanner.groups(split, List.of("t1", "t2")));
        assertEquals(3, AssignmentPlanner.groups(split, List.of("t1", "t2", "t3")), "a team nobody reviews is a group alone");
        Map<String, List<String>> joined = Map.of("a", List.of("t1", "t2"), "b", List.of("t2", "t3"));
        assertEquals(1, AssignmentPlanner.groups(joined, List.of("t1", "t2", "t3")));
        assertEquals(0, AssignmentPlanner.groups(Map.of(), List.of()));
    }

    /**
     * Random events with a fixed seed (printed, so a failure can be replayed): the planner either
     * gives a sound plan or refuses, and on small events it refuses only when no connected plan
     * exists at all (checked by trying every plan).
     */
    @Test
    void randomEventsGiveSoundPlansOrAJustifiedRefusal() {
        long seed = 20261206L;
        System.out.println("AssignmentPlannerTest seed " + seed);
        Random random = new Random(seed);
        int planned = 0;
        for (int run = 0; run < 400; run++) {
            int teams = 1 + random.nextInt(run < 200 ? 4 : 25);
            int judgeCount = 1 + random.nextInt(run < 200 ? 5 : 40);
            int k = 1 + random.nextInt(Math.min(4, judgeCount));
            List<String> teamIds = new ArrayList<>();
            for (int t = 0; t < teams; t++) {
                teamIds.add("t" + t);
            }
            Map<String, String> js = new LinkedHashMap<>();
            for (int j = 0; j < judgeCount; j++) {
                js.put("j" + j, random.nextInt(3) == 0 ? "" : teamIds.get(random.nextInt(teams)));
            }
            String context = "run " + run + " teams " + teams + " judges " + js + " k " + k;
            try {
                AssignmentPlanner.Plan plan = AssignmentPlanner.plan(teamIds, js, k);
                check(plan, teamIds, js, k);
                planned++;
            } catch (IllegalArgumentException refused) {
                // one reviewer per team for several teams is refused on purpose (oneReviewerPerTeamCannotLinkSeveralTeams)
                if (run < 200 && !(k == 1 && teams > 1) && Math.pow(judgeCount, k * teams) < 2_000_000) {
                    assertFalse(connectedPlanExists(teamIds, js, k), context + " refused: " + refused.getMessage());
                }
            }
        }
        assertTrue(planned > 150, "most random events can be planned: " + planned);
    }

    /** Every team has k distinct reviewers, none their own team, both views agree, one group, loads even. */
    private static void check(AssignmentPlanner.Plan plan, List<String> teams, Map<String, String> judges, int k) {
        assertEquals(new HashSet<>(teams), plan.judgesByTeam().keySet());
        assertEquals(judges.keySet(), plan.teamsByJudge().keySet());
        int min = Integer.MAX_VALUE;
        int max = 0;
        for (String team : teams) {
            List<String> reviewers = plan.judgesByTeam().get(team);
            assertEquals(k, reviewers.size(), team);
            assertEquals(k, new HashSet<>(reviewers).size(), "distinct reviewers for " + team);
            for (String judge : reviewers) {
                assertFalse(team.equals(judges.get(judge)), judge + " reviews own team " + team);
                assertTrue(plan.teamsByJudge().get(judge).contains(team));
            }
        }
        int pairs = 0;
        for (Map.Entry<String, List<String>> e : plan.teamsByJudge().entrySet()) {
            pairs += e.getValue().size();
            min = Math.min(min, e.getValue().size());
            max = Math.max(max, e.getValue().size());
        }
        assertEquals(teams.size() * k, pairs);
        assertEquals(1, AssignmentPlanner.groups(plan.teamsByJudge(), teams), "connected");
        if (judges.values().stream().allMatch(String::isEmpty)) {
            assertTrue(max - min <= 1, "even loads without conflicts: " + plan.teamsByJudge());
        }
    }

    /** Tries every choice of k reviewers per team. */
    private static boolean connectedPlanExists(List<String> teams, Map<String, String> judges, int k) {
        List<List<String>> options = new ArrayList<>();
        for (String team : teams) {
            List<String> eligible = judges.keySet().stream().filter(j -> !team.equals(judges.get(j))).toList();
            List<String> subsets = new ArrayList<>();
            subsetsOf(eligible, k, 0, new ArrayList<>(), subsets);
            if (subsets.isEmpty()) {
                return false;
            }
            options.add(subsets);
        }
        return search(teams, options, 0, new LinkedHashMap<>());
    }

    private static void subsetsOf(List<String> items, int k, int from, List<String> chosen, List<String> out) {
        if (chosen.size() == k) {
            out.add(String.join(",", chosen));
            return;
        }
        for (int i = from; i < items.size(); i++) {
            chosen.add(items.get(i));
            subsetsOf(items, k, i + 1, chosen, out);
            chosen.remove(chosen.size() - 1);
        }
    }

    private static boolean search(List<String> teams, List<List<String>> options, int index, Map<String, List<String>> byJudge) {
        if (index == teams.size()) {
            return AssignmentPlanner.groups(byJudge, teams) == 1;
        }
        for (String subset : options.get(index)) {
            Map<String, List<String>> next = new LinkedHashMap<>();
            byJudge.forEach((j, ts) -> next.put(j, new ArrayList<>(ts)));
            for (String judge : subset.split(",")) {
                next.computeIfAbsent(judge, x -> new ArrayList<>()).add(teams.get(index));
            }
            if (search(teams, options, index + 1, next)) {
                return true;
            }
        }
        return false;
    }
}
