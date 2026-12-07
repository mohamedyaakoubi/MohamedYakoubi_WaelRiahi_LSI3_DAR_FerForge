package tn.fss.ferforge.server.fairness;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import tn.fss.ferforge.common.dto.Criterion;
import tn.fss.ferforge.common.dto.Grid;
import tn.fss.ferforge.common.grid.Grids;
import tn.fss.ferforge.server.core.Journal;

/**
 * Builds the analysis request of one round from the record alone (design F12, F13). Anyone with a
 * copy of the record can therefore build the same request and get the same report (threat model
 * T57); even the seed of the random resamples is taken from it. Field names follow
 * {@code idl/FerForge.idl}. Reading stops at the next round's opening: nothing that happens later
 * changes the request of an earlier round.
 */
public final class FairnessInput {

    private static final long MAX_GAP_MILLIS = 604_800_000L; // the limit of the fairness service: 7 days

    private Grid grid;
    private final Map<String, Boolean> onTime = new HashMap<>();
    private final Map<String, String> ownTeamOfCode = new HashMap<>();
    private final Map<String, String> judges = new TreeMap<>(); // judge to own team ("" for none), in id order
    private List<String> teams;
    private Map<String, List<String>> plan = Map.of();
    private final List<Map<String, Object>> evaluations = new ArrayList<>();
    private final Map<String, Long> lastSent = new HashMap<>();
    private String lastHash;

    private FairnessInput() {}

    public static Map<String, Object> of(List<Journal.Entry> entries, String roundId, int bootstrapRuns) {
        FairnessInput input = new FairnessInput();
        for (Journal.Entry entry : entries) {
            if (input.teams != null && entry.type().equals("round-opened")) {
                break;
            }
            input.read(entry, roundId);
        }
        if (input.teams == null) {
            throw new IllegalArgumentException("no round " + roundId);
        }
        return input.request(roundId, bootstrapRuns);
    }

    @SuppressWarnings("unchecked")
    private void read(Journal.Entry entry, String roundId) {
        Map<String, Object> p = entry.payload();
        switch (entry.type()) {
            case "event-created" -> {
                grid = Grids.fromMap((Map<String, Object>) p.get("grid"));
                ((List<Map<String, Object>>) p.get("teams")).forEach(t -> onTime.put((String) t.get("id"), Boolean.TRUE.equals(t.get("onTime"))));
            }
            case "event-ended" -> { // the next event starts with no teams, codes or judges
                onTime.clear();
                ownTeamOfCode.clear();
                judges.clear();
                lastSent.clear();
            }
            case "team-on-time" -> onTime.put((String) p.get("teamId"), Boolean.TRUE.equals(p.get("onTime")));
            case "code-issued" -> ownTeamOfCode.put((String) p.get("codeHash"), (String) p.get("ownTeam"));
            case "judge-enrolled" -> judges.put((String) p.get("judgeId"), ownTeamOfCode.get((String) p.get("codeHash")));
            case "round-opened" -> {
                if (roundId.equals(p.get("roundId"))) {
                    teams = (List<String>) p.get("teams");
                    plan = (Map<String, List<String>>) p.getOrDefault("assignment", Map.of());
                    lastHash = entry.hash();
                }
            }
            case "score" -> {
                if (roundId.equals(p.get("roundId"))) {
                    evaluations.add(evaluation(p, entry.serverMillis()));
                    lastHash = entry.hash();
                }
            }
            default -> { } // the other records say nothing about scores
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> evaluation(Map<String, Object> p, long serverMillis) {
        String judge = (String) p.get("judgeId");
        Map<String, Object> given = (Map<String, Object>) p.get("marks");
        List<Map<String, Object>> marks = new ArrayList<>();
        int total = grid.bonusTenths(((List<String>) p.get("bonus")).size());
        for (Criterion c : grid.criteria()) {
            int tenths = ((Number) given.get(c.id())).intValue();
            marks.add(Map.of("criterionId", c.id(), "tenths", tenths));
            total += tenths;
        }
        Long previous = lastSent.put(judge, serverMillis);
        long gap = previous == null ? -1 : serverMillis - previous;
        return Map.of("judgeId", judge, "teamId", p.get("teamId"), "totalTenths", total, "marks", marks,
                // wall time, for statistics only: a system date changed in between gives no gap
                "gapMillis", gap < 0 || gap > MAX_GAP_MILLIS ? -1L : gap);
    }

    private Map<String, Object> request(String roundId, int bootstrapRuns) {
        int system = grid.systemItems().stream().mapToInt(s -> s.maxTenths()).sum();
        List<Map<String, Object>> assigned = new ArrayList<>();
        judges.forEach((judge, own) -> {
            List<String> owed = plan.isEmpty() ? teams.stream().filter(t -> !t.equals(own)).toList() : plan.getOrDefault(judge, List.of());
            owed.forEach(team -> assigned.add(Map.of("judgeId", judge, "teamId", team)));
        });
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("roundId", roundId);
        request.put("criteria", grid.criteria().stream().map(c -> Map.<String, Object>of("id", c.id(), "maxTenths", c.maxTenths())).toList());
        request.put("teams", teams.stream()
                .map(t -> Map.<String, Object>of("id", t, "extraTenths", onTime.get(t) ? system : 0)).toList());
        request.put("evaluations", evaluations);
        request.put("assigned", assigned);
        request.put("bootstrapRuns", bootstrapRuns);
        // the first 64 bits of the fingerprint of the round's last score, halved to stay positive
        request.put("seed", Long.parseUnsignedLong(lastHash.substring(0, 16), 16) >>> 1);
        return request;
    }
}
