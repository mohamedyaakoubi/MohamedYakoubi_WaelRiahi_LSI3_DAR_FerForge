package tn.fss.ferforge.messaging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** F7 and F17: the presence picture survives its JSON form, and nothing else passes for it. */
class PresenceEventTest {

    @Test
    void anEventSurvivesItsJsonForm() {
        PresenceEvent event = new PresenceEvent(List.of(new PresenceEvent.Judge("rev-1", true, 1),
                new PresenceEvent.Judge("judge-1", false, -1)), Map.of("bad signature", 2L));
        assertEquals(event, PresenceEvent.fromJson(event.toJson()));
    }

    @Test
    void theJsonNamesEveryField() {
        PresenceEvent event = new PresenceEvent(List.of(new PresenceEvent.Judge("rev-1", true, 1)), Map.of("unknown judge", 1L));
        assertEquals("{\"dropped\":{\"unknown judge\":1},\"judges\":[{\"judgeId\":\"rev-1\",\"online\":true,\"secondsSinceLastSeen\":1}],"
                + "\"type\":\"presence\"}", event.toJson());
    }

    @Test
    void aRankingIsNotAPresenceEvent() {
        String ranking = new RankingEvent(1, "R1", 300, List.of()).toJson();
        assertEquals("not a presence event", assertThrows(IllegalArgumentException.class, () -> PresenceEvent.fromJson(ranking)).getMessage());
    }
}
