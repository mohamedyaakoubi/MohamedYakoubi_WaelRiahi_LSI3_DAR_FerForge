package tn.fss.ferforge.messaging;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import tn.fss.ferforge.common.json.CanonicalJson;

/**
 * The ranking of the current round, published after each change (design F6). {@code seq} is the
 * record position of the change plus one: it grows with the record and keeps growing after a
 * server restart, so a screen can drop an older ranking. Gaps are normal (most record entries
 * publish no ranking), and each event carries the whole ranking, so a skipped one loses nothing.
 * {@code maxTenths} is the grid's highest possible total, so a screen can show "18.5 / 30".
 */
public record RankingEvent(long seq, String roundId, int maxTenths, List<Row> rows) {

    public static final String TYPE = "ranking";

    public RankingEvent {
        rows = List.copyOf(rows);
    }

    /**
     * One team's line: its display name, its average total in tenths (the average of its
     * evaluations, plus any points the system fills in) and how many evaluations it has.
     */
    public record Row(String teamId, String name, int averageTenths, int count) {}

    /** A line with the rank a screen shows; rank 0 means no evaluation yet, so no rank. */
    public record Ranked(int rank, Row row) {}

    /**
     * The rank of each line, by the rule every screen follows (the public page has the same one in
     * {@code web/src/live.ts}): equal averages share a rank and the next rank is skipped (4, 4, 6), and
     * teams with no evaluation come last, without a rank. The given order is kept otherwise.
     */
    public static List<Ranked> ranked(List<Row> rows) {
        List<Ranked> ranked = new ArrayList<>();
        for (Row row : rows) {
            if (row.count() > 0) {
                Ranked last = ranked.isEmpty() ? null : ranked.get(ranked.size() - 1);
                boolean tied = last != null && last.row().averageTenths() == row.averageTenths();
                ranked.add(new Ranked(tied ? last.rank() : ranked.size() + 1, row));
            }
        }
        for (Row row : rows) {
            if (row.count() <= 0) {
                ranked.add(new Ranked(0, row));
            }
        }
        return ranked;
    }

    public String toJson() {
        List<Map<String, Object>> list = new ArrayList<>();
        for (Row row : rows) {
            list.add(Map.of("teamId", row.teamId(), "name", row.name(), "averageTenths", row.averageTenths(),
                    "count", row.count()));
        }
        return CanonicalJson.write(Map.of("type", TYPE, "seq", seq, "roundId", roundId, "maxTenths", maxTenths,
                "rows", list));
    }

    @SuppressWarnings("unchecked")
    public static RankingEvent fromJson(String json) {
        Map<String, Object> map = CanonicalJson.read(json);
        if (!TYPE.equals(map.get("type"))) {
            throw new IllegalArgumentException("not a ranking event: " + map.get("type"));
        }
        List<Row> rows = new ArrayList<>();
        for (Map<String, Object> row : (List<Map<String, Object>>) map.get("rows")) {
            rows.add(new Row((String) row.get("teamId"), (String) row.get("name"),
                    ((Number) row.get("averageTenths")).intValue(), ((Number) row.get("count")).intValue()));
        }
        return new RankingEvent(((Number) map.get("seq")).longValue(), (String) map.get("roundId"),
                ((Number) map.get("maxTenths")).intValue(), rows);
    }
}
