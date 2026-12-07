package tn.fss.ferforge.server.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import tn.fss.ferforge.messaging.RankingEvent;

/**
 * Builds the current round's ranking and hands it to the JMS publisher (design F6): each team's
 * average total, plus the points the system fills in for teams that were on time, best first and
 * ties by name. A failed publish never undoes the recorded change; the next event carries the full
 * ranking again.
 */
final class Ranking {

    private final EventState state;
    private final Consumer<RankingEvent> publisher;

    Ranking(EventState state, Consumer<RankingEvent> publisher) {
        this.state = state;
        this.publisher = publisher;
    }

    /** After the event ended: an empty ranking with no round, so every screen clears. */
    void publishEmpty(long position) {
        try {
            publisher.accept(new RankingEvent(position + 1, "", 0, List.of()));
        } catch (RuntimeException e) {
            // the end is already recorded; a screen that missed it reads the empty round view
        }
    }

    /** Publishes the ranking after the record entry at {@code position}; its number is position + 1. */
    void publish(long position, Map<String, long[]> roundTotals) {
        Round round = state.round();
        if (round == null) {
            return;
        }
        EventState.EventInfo event = state.event();
        int system = event.grid().systemItems().stream().mapToInt(s -> s.maxTenths()).sum();
        List<RankingEvent.Row> rows = new ArrayList<>();
        for (String teamId : round.teams()) {
            EventState.Team team = event.teams().get(teamId);
            long[] t = roundTotals.getOrDefault(teamId, new long[2]);
            int average = t[1] == 0 ? 0 : (int) Math.round((double) t[0] / t[1]);
            rows.add(new RankingEvent.Row(teamId, team.name(), average + (team.onTime() ? system : 0), (int) t[1]));
        }
        rows.sort(Comparator.comparingInt(RankingEvent.Row::averageTenths).reversed().thenComparing(RankingEvent.Row::name));
        try {
            publisher.accept(new RankingEvent(position + 1, round.id(), event.grid().maxTotalTenths(), rows));
        } catch (RuntimeException e) {
            // the change is already recorded; the next event carries the full ranking again
        }
    }
}
