package tn.fss.ferforge.server.fairness;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Plans who reviews which team before a round opens (design F9, section 13; threat model T58).
 * Each team gets exactly k reviewers, nobody reviews their own team (F8), the work is spread
 * evenly, and judges and teams form one connected group: every judge is linked to every other
 * through teams they share. Without that link the fairness model cannot tell a harsh judge from
 * a weak team (ADR 0009), so a plan that cannot be connected is refused.
 *
 * <p>How: the team with the fewest possible reviewers goes first and gets the k least busy ones.
 * Each next team is one that a judge already in the plan may review; its first reviewer is the
 * least busy such judge, which keeps the plan connected, and the others are the least busy
 * judges of all. Ties follow the order of the lists given, so the same input gives the same plan.
 */
public final class AssignmentPlanner {

    /** Who reviews what, seen from both sides. Every judge given appears, with an empty list if idle. */
    public record Plan(Map<String, List<String>> teamsByJudge, Map<String, List<String>> judgesByTeam) {}

    private AssignmentPlanner() {}

    /**
     * @param teams the round's teams, in order
     * @param judges each judge's id and own team ("" for none), in order
     * @param reviewersPerTeam k
     */
    public static Plan plan(List<String> teams, Map<String, String> judges, int reviewersPerTeam) {
        int k = reviewersPerTeam;
        if (teams.isEmpty() || judges.isEmpty()) {
            throw new IllegalArgumentException("a plan needs teams and enrolled judges");
        }
        if (new HashSet<>(teams).size() != teams.size()) {
            throw new IllegalArgumentException("a team is listed twice");
        }
        if (k < 1 || k > judges.size()) {
            throw new IllegalArgumentException("reviewers per team must be from 1 to " + judges.size() + " (the enrolled judges)");
        }
        if (k == 1 && teams.size() > 1) {
            throw new IllegalArgumentException("a connected plan needs at least 2 reviewers per team");
        }
        List<String> judgeOrder = new ArrayList<>(judges.keySet());
        Map<String, List<String>> eligible = new LinkedHashMap<>();
        for (String team : teams) {
            List<String> possible = judgeOrder.stream().filter(j -> !team.equals(judges.get(j))).toList();
            if (possible.size() < k) {
                throw new IllegalArgumentException("team " + team + " has only " + possible.size()
                        + " possible reviewers (its own members left out), " + k + " asked");
            }
            eligible.put(team, possible);
        }

        Map<String, Integer> load = new HashMap<>();
        judgeOrder.forEach(j -> load.put(j, 0));
        Comparator<String> leastBusy = Comparator.comparingInt(load::get);
        Set<String> inPlan = new HashSet<>();
        Map<String, List<String>> judgesByTeam = new LinkedHashMap<>();
        List<String> waiting = new ArrayList<>(teams);
        Comparator<String> hardestFirst = Comparator.comparingInt(t -> eligible.get(t).size());

        while (!waiting.isEmpty()) {
            String team;
            List<String> chosen = new ArrayList<>();
            if (inPlan.isEmpty()) {
                team = waiting.stream().min(hardestFirst).orElseThrow();
            } else {
                team = waiting.stream().filter(t -> eligible.get(t).stream().anyMatch(inPlan::contains))
                        .min(hardestFirst).orElseThrow(() -> new IllegalArgumentException(
                                "no connected plan: the judges left for teams " + waiting
                                        + " all belong to them; add judges or lower the reviewers per team"));
                chosen.add(eligible.get(team).stream().filter(inPlan::contains).min(leastBusy).orElseThrow());
            }
            eligible.get(team).stream().filter(j -> !chosen.contains(j)).sorted(leastBusy)
                    .limit(k - chosen.size()).forEach(chosen::add);
            for (String judge : chosen) {
                load.merge(judge, 1, Integer::sum);
                inPlan.add(judge);
            }
            chosen.sort(Comparator.comparingInt(judgeOrder::indexOf));
            judgesByTeam.put(team, List.copyOf(chosen));
            waiting.remove(team);
        }

        Map<String, List<String>> teamsByJudge = new LinkedHashMap<>();
        judgeOrder.forEach(j -> teamsByJudge.put(j, new ArrayList<>()));
        Map<String, List<String>> byTeamInOrder = new LinkedHashMap<>();
        for (String team : teams) {
            byTeamInOrder.put(team, judgesByTeam.get(team));
            judgesByTeam.get(team).forEach(j -> teamsByJudge.get(j).add(team));
        }
        teamsByJudge.replaceAll((j, list) -> List.copyOf(list));
        return new Plan(teamsByJudge, byTeamInOrder);
    }

    /**
     * How many separate groups judges and teams form, linking a judge to each team they review.
     * Judges with no team are left out; a team nobody reviews is a group of its own. One group
     * means the design is connected.
     */
    public static int groups(Map<String, List<String>> teamsByJudge, Collection<String> teams) {
        Map<String, String> parent = new HashMap<>();
        for (String team : teams) {
            parent.put("t:" + team, "t:" + team);
        }
        for (Map.Entry<String, List<String>> e : teamsByJudge.entrySet()) {
            if (e.getValue().isEmpty()) {
                continue;
            }
            String judge = "j:" + e.getKey();
            parent.putIfAbsent(judge, judge);
            for (String team : e.getValue()) {
                parent.putIfAbsent("t:" + team, "t:" + team);
                parent.put(root(parent, judge), root(parent, "t:" + team));
            }
        }
        Set<String> roots = new HashSet<>();
        for (String node : parent.keySet()) {
            roots.add(root(parent, node));
        }
        return roots.size();
    }

    private static String root(Map<String, String> parent, String node) {
        String r = node;
        while (!parent.get(r).equals(r)) {
            r = parent.get(r);
        }
        return r;
    }
}
