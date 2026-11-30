package tn.fss.ferforge.messaging;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import tn.fss.ferforge.common.json.CanonicalJson;

/**
 * Who is here, published every 2 s on the presence topic for the organizer's console (design F7,
 * F17). Each event carries the whole picture, so a console that starts late or reconnects needs
 * only the last one (the broker keeps it, ADR 0013). {@code dropped} counts the heartbeats the
 * server refused, by reason (ASVS v5.0.0-16.3.3).
 */
public record PresenceEvent(List<Judge> judges, Map<String, Long> dropped) {

    public static final String TYPE = "presence";

    /** One judge: online or not, and seconds since the last heartbeat (-1: never seen). */
    public record Judge(String judgeId, boolean online, long secondsSinceLastSeen) {}

    public PresenceEvent {
        judges = List.copyOf(judges);
        dropped = Map.copyOf(dropped);
    }

    public String toJson() {
        List<Map<String, Object>> list = new ArrayList<>();
        for (Judge judge : judges) {
            list.add(Map.of("judgeId", judge.judgeId(), "online", judge.online(), "secondsSinceLastSeen", judge.secondsSinceLastSeen()));
        }
        return CanonicalJson.write(Map.of("type", TYPE, "judges", list, "dropped", new TreeMap<>(dropped)));
    }

    @SuppressWarnings("unchecked")
    public static PresenceEvent fromJson(String json) {
        Map<String, Object> map = CanonicalJson.read(json);
        if (!TYPE.equals(map.get("type"))) {
            throw new IllegalArgumentException("not a presence event");
        }
        List<Judge> judges = new ArrayList<>();
        for (Map<String, Object> j : (List<Map<String, Object>>) map.get("judges")) {
            judges.add(new Judge((String) j.get("judgeId"), Boolean.TRUE.equals(j.get("online")),
                    ((Number) j.get("secondsSinceLastSeen")).longValue()));
        }
        Map<String, Long> dropped = new TreeMap<>();
        ((Map<String, Object>) map.get("dropped")).forEach((reason, count) -> dropped.put(reason, ((Number) count).longValue()));
        return new PresenceEvent(judges, dropped);
    }
}
