package tn.fss.ferforge.console;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import tn.fss.ferforge.common.dto.CommandResult;
import tn.fss.ferforge.common.json.CanonicalJson;

/**
 * The organizer's "Reviews by reviewer" (design F17): who scored which team, with the marks and the
 * words, shown by reviewer and saved as CSV for grading a peer review. Read from the server's
 * {@code reviews} answer, which only the organizer's key gets.
 */
final class Reviews {

    private Reviews() {}

    /** One evaluation as the server sends it. */
    record Line(String reviewer, String ownTeam, String round, String team, int totalTenths, Map<String, Integer> marks,
                Map<String, String> comments, String works, String improve, Map<String, String> bonus) {}

    @SuppressWarnings("unchecked")
    static List<Line> lines(CommandResult result) {
        List<Line> lines = new ArrayList<>();
        new TreeMap<>(result.data()).forEach((key, json) -> {
            if (!key.startsWith("review:")) {
                return;
            }
            Map<String, Object> m = CanonicalJson.read(json);
            Map<String, Integer> marks = new TreeMap<>();
            ((Map<String, Object>) m.getOrDefault("marks", Map.of())).forEach((k, v) -> marks.put(k, ((Number) v).intValue()));
            String own = (String) m.get("ownTeamName");
            lines.add(new Line((String) m.get("reviewer"), own == null || own.isEmpty() ? "" : own, (String) m.get("round"),
                    (String) m.get("teamName"), ((Number) m.get("totalTenths")).intValue(), marks,
                    new TreeMap<>((Map<String, String>) m.getOrDefault("comments", Map.of())), (String) m.get("works"),
                    (String) m.get("improve"), new TreeMap<>((Map<String, String>) m.getOrDefault("bonus", Map.of()))));
        });
        return lines;
    }

    private static String points(int tenths) {
        return tenths % 10 == 0 ? String.valueOf(tenths / 10) : String.format(Locale.ROOT, "%.1f", tenths / 10.0);
    }

    /** By reviewer, for the screen. */
    static String text(CommandResult result) {
        if (!result.ok()) {
            return "Refused: " + result.message();
        }
        List<Line> lines = lines(result);
        if (lines.isEmpty()) {
            return "No evaluation in this event yet.";
        }
        StringBuilder out = new StringBuilder(result.message()).append(". Only you see the reviewers; teams never do.\n");
        String current = null;
        for (Line l : lines) {
            if (!l.reviewer().equals(current)) {
                current = l.reviewer();
                out.append('\n').append(current).append(l.ownTeam().isEmpty() ? "" : " (own team: " + l.ownTeam() + ")").append('\n');
            }
            out.append("  ").append(l.round()).append(", ").append(l.team()).append(": ").append(points(l.totalTenths())).append(" points\n");
            l.comments().forEach((criterion, text) -> {
                if (text != null && !text.isBlank()) {
                    out.append("    ").append(criterion).append(": ").append(text.strip()).append('\n');
                }
            });
            if (l.works() != null && !l.works().isBlank()) {
                out.append("    What works: ").append(l.works().strip()).append('\n');
            }
            if (l.improve() != null && !l.improve().isBlank()) {
                out.append("    What to improve: ").append(l.improve().strip()).append('\n');
            }
        }
        return out.toString();
    }

    /** One row per evaluation; marks and comments as "criterion=value" pairs, so every grid fits the same columns. */
    static String csv(CommandResult result) {
        StringBuilder out = new StringBuilder("reviewer,own_team,round,team,total_points,marks,comments,what_works,what_to_improve,bonus\n");
        for (Line l : lines(result)) {
            List<String> marks = new ArrayList<>();
            l.marks().forEach((k, v) -> marks.add(k + "=" + points(v)));
            List<String> comments = new ArrayList<>();
            l.comments().forEach((k, v) -> comments.add(k + "=" + v));
            List<String> bonus = new ArrayList<>();
            l.bonus().forEach((k, v) -> bonus.add(k + "=" + v));
            out.append(String.join(",", cell(l.reviewer()), cell(l.ownTeam()), cell(l.round()), cell(l.team()),
                    cell(points(l.totalTenths())), cell(String.join("; ", marks)), cell(String.join("; ", comments)),
                    cell(l.works()), cell(l.improve()), cell(String.join("; ", bonus)))).append('\n');
        }
        return out.toString();
    }

    /**
     * A CSV cell, quoted when needed. A text that starts with =, +, - or @ gets a leading apostrophe, so
     * a spreadsheet never runs a reviewer's comment as a formula (CSV injection).
     */
    static String cell(String value) {
        String v = value == null ? "" : value;
        if (!v.isEmpty() && "=+-@".indexOf(v.charAt(0)) >= 0) {
            v = "'" + v;
        }
        if (v.contains(",") || v.contains("\"") || v.contains("\n") || v.contains("\r")) {
            v = "\"" + v.replace("\"", "\"\"") + "\"";
        }
        return v;
    }
}
