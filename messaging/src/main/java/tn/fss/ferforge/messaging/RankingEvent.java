package tn.fss.ferforge.messaging;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import tn.fss.ferforge.common.json.CanonicalJson;

/**
 * The ranking published after each accepted score. {@code seq} is the record position of that score
 * plus one: it grows with the record and keeps growing after a server restart, so a screen
 * can tell that it missed events (design F6).
 */
public record RankingEvent(long seq, String roundId, List<Row> rows) {

    public static final String TYPE = "ranking";

    /** One team's line: total of all marks in tenths, and how many marks. */
    public record Row(String teamId, long totalTenths, int count) {
        public long averageTenths() {
            return count == 0 ? 0 : Math.round((double) totalTenths / count);
        }
    }

    public String toJson() {
        List<Map<String, Object>> list = new ArrayList<>();
        for (Row row : rows) {
            list.add(Map.of("teamId", row.teamId(), "totalTenths", row.totalTenths(), "count", row.count()));
        }
        return CanonicalJson.write(Map.of("type", TYPE, "seq", seq, "roundId", roundId, "rows", list));
    }

    @SuppressWarnings("unchecked")
    public static RankingEvent fromJson(String json) {
        Map<String, Object> map = CanonicalJson.read(json);
        if (!TYPE.equals(map.get("type"))) {
            throw new IllegalArgumentException("not a ranking event: " + map.get("type"));
        }
        List<Row> rows = new ArrayList<>();
        for (Map<String, Object> row : (List<Map<String, Object>>) map.get("rows")) {
            rows.add(new Row((String) row.get("teamId"), ((Number) row.get("totalTenths")).longValue(),
                    ((Number) row.get("count")).intValue()));
        }
        return new RankingEvent(((Number) map.get("seq")).longValue(), (String) map.get("roundId"), List.copyOf(rows));
    }
}
