package tn.fss.ferforge.server.core;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import tn.fss.ferforge.common.dto.Grid;
import tn.fss.ferforge.common.dto.RoundView;
import tn.fss.ferforge.common.dto.TeamView;
import tn.fss.ferforge.common.grid.Grids;

/**
 * The event and its rounds (design F1, ADR 0006): the teams, the grid, the current round, and how
 * a round that was open when the server stopped resumes (threat model T30). Not thread-safe on its
 * own: the engine's lock guards it.
 */
final class EventState {

    record Team(String id, String name, boolean onTime) {}

    record EventInfo(String eventId, String title, Map<String, Team> teams, Grid grid) {}

    /** A round as the record describes it, followed while the record is read again at start. */
    private record RoundRecord(String id, List<String> teams, long durationSeconds, long openedMillis, String nonce,
                               long extraSeconds, boolean closed) {}

    private final RecordWriter record;
    private final Clock clock;
    private EventInfo event;
    private Round round;
    private final Set<String> roundIds = new HashSet<>(); // every round of the record, all events: an id is never reused
    private final Set<String> eventRounds = new HashSet<>(); // the rounds of the current event only
    private RoundRecord lastRound;
    private long lastMillis;
    /** The current round's plan (design F9): judge to the teams they review; empty when every judge reviews every team. */
    private Map<String, List<String>> assignment = Map.of();

    EventState(RecordWriter record, Clock clock) {
        this.record = record;
        this.clock = clock;
    }

    /** The event, or null before it is created. */
    EventInfo event() {
        return event;
    }

    EventInfo requireEvent() {
        if (event == null) {
            throw new Refusal("no event yet");
        }
        return event;
    }

    /** The current or last round, or null before the first one opens. */
    Round round() {
        return round;
    }

    boolean roundOpen() {
        return round != null && round.isOpen(clock);
    }

    boolean roundIdUsed(String roundId) {
        return roundIds.contains(roundId);
    }

    /** Whether the round belongs to the current event (an ended event's rounds are set aside). */
    boolean roundInEvent(String roundId) {
        return eventRounds.contains(roundId);
    }

    /** Whether the round belongs to the current event and is closed (by the organizer or by its deadline). */
    boolean roundClosedInEvent(String roundId) {
        return eventRounds.contains(roundId) && !(round != null && round.id().equals(roundId) && round.isOpen(clock));
    }

    /** The first round id R1, R2, ... that the record has not used yet, to suggest to the organizer. */
    String nextRoundId() {
        int n = 1;
        while (roundIds.contains("R" + n)) {
            n++;
        }
        return "R" + n;
    }

    /**
     * Ends the current event (design F1): an entry in the record, so nothing is erased. The event,
     * its rounds and its codes are set aside, and the next event can be created on the same server.
     * Refused while a round is open: close it first, so no evaluation is cut off silently.
     */
    Journal.Entry end(String reason, long seq) {
        EventInfo current = requireEvent();
        if (roundOpen()) {
            throw new Refusal("round " + round.id() + " is still open; close it first");
        }
        Journal.Entry entry = record.append("event-ended", Map.of("seq", seq, "eventId", current.eventId(), "reason", reason));
        replayEventEnded();
        return entry;
    }

    void create(Map<String, Object> payload) {
        if (event != null) {
            throw new Refusal("an event already exists");
        }
        record.append("event-created", payload);
        replayEventCreated(payload);
    }

    Journal.Entry setOnTime(String teamId, boolean onTime, long seq) {
        Map<String, Object> payload = Map.of("seq", seq, "teamId", teamId, "onTime", onTime);
        Journal.Entry entry = record.append("team-on-time", payload);
        replayTeamOnTime(payload);
        return entry;
    }

    /** {@code plan} is empty when every enrolled judge reviews every team of the round. */
    Journal.Entry openRound(String roundId, List<String> teams, int seconds, long seq, Map<String, List<String>> plan) {
        String nonce = Round.newNonce();
        Map<String, Object> payload = new HashMap<>(Map.of("seq", seq, "roundId", roundId, "teams", teams,
                "durationSeconds", seconds, "openedMillis", clock.wallMillis(), "nonce", nonce));
        if (!plan.isEmpty()) {
            payload.put("assignment", plan); // the plan is part of the round: a restart restores it (T59)
        }
        Journal.Entry entry = record.append("round-opened", payload);
        roundIds.add(roundId);
        eventRounds.add(roundId);
        round = Round.open(roundId, teams, seconds, nonce, clock);
        assignment = Map.copyOf(plan);
        return entry;
    }

    /** Whether the current round's plan lets this judge evaluate this team (always, in a round without a plan). */
    boolean assigned(String judgeId, String teamId) {
        return assignment.isEmpty() || assignment.getOrDefault(judgeId, List.of()).contains(teamId);
    }

    /** The current round's teams this judge owes an evaluation: the plan's, or every team but their own. */
    List<String> owedBy(String judgeId, String ownTeam) {
        if (round == null) {
            return List.of();
        }
        if (!assignment.isEmpty()) {
            return assignment.getOrDefault(judgeId, List.of());
        }
        return round.teams().stream().filter(team -> !team.equals(ownTeam)).toList();
    }

    void extend(String roundId, int extraSeconds, String reason, long seq) {
        requireOpen(roundId);
        record.append("round-extended", Map.of("seq", seq, "roundId", roundId, "extraSeconds", extraSeconds, "reason", reason));
        round.extend(extraSeconds);
    }

    Journal.Entry close(String roundId, long seq) {
        requireOpen(roundId);
        Journal.Entry entry = record.append("round-closed", Map.of("seq", seq, "roundId", roundId));
        round.close();
        return entry;
    }

    private void requireOpen(String roundId) {
        if (round == null || !round.id().equals(roundId) || !round.isOpen(clock)) {
            throw new Refusal("round " + roundId + " is not open");
        }
    }

    RoundView view(String serverPublicKey) {
        if (event == null) {
            return RoundView.none(serverPublicKey);
        }
        List<String> teamIds = round == null ? List.copyOf(event.teams().keySet()) : round.teams();
        List<TeamView> teams = teamIds.stream().map(id -> new TeamView(id, event.teams().get(id).name())).toList();
        if (round == null) {
            return new RoundView("", teams, false, 0, "", serverPublicKey, event.grid());
        }
        return new RoundView(round.id(), teams, round.isOpen(clock), round.remainingMillis(clock), round.nonce(),
                serverPublicKey, event.grid());
    }

    // ------------------------------------------------------------------ rebuilding from the record

    void noteTime(long serverMillis) {
        lastMillis = Math.max(lastMillis, serverMillis);
    }

    @SuppressWarnings("unchecked")
    void replayEventCreated(Map<String, Object> p) {
        Map<String, Team> teams = new LinkedHashMap<>();
        for (Map<String, Object> t : (List<Map<String, Object>>) p.get("teams")) {
            teams.put((String) t.get("id"), new Team((String) t.get("id"), (String) t.get("name"), Boolean.TRUE.equals(t.get("onTime"))));
        }
        event = new EventInfo((String) p.get("eventId"), (String) p.get("title"), teams,
                Grids.fromMap((Map<String, Object>) p.get("grid")));
    }

    void replayTeamOnTime(Map<String, Object> p) {
        Map<String, Team> teams = new LinkedHashMap<>(event.teams());
        Team t = teams.get((String) p.get("teamId"));
        teams.put(t.id(), new Team(t.id(), t.name(), Boolean.TRUE.equals(p.get("onTime"))));
        event = new EventInfo(event.eventId(), event.title(), teams, event.grid());
    }

    @SuppressWarnings("unchecked")
    void replayRoundOpened(Map<String, Object> p) {
        roundIds.add((String) p.get("roundId"));
        eventRounds.add((String) p.get("roundId"));
        Map<String, List<String>> plan = new HashMap<>();
        if (p.get("assignment") instanceof Map<?, ?> recorded) {
            recorded.forEach((judge, teams) -> plan.put((String) judge, List.copyOf((List<String>) teams)));
        }
        assignment = Map.copyOf(plan);
        lastRound = new RoundRecord((String) p.get("roundId"), (List<String>) p.get("teams"),
                ((Number) p.get("durationSeconds")).longValue(), ((Number) p.get("openedMillis")).longValue(),
                (String) p.get("nonce"), 0, false);
    }

    /** After an {@code event-ended} entry: no event, no round, no plan; round ids stay used. */
    void replayEventEnded() {
        event = null;
        round = null;
        lastRound = null;
        assignment = Map.of();
        eventRounds.clear();
    }

    void replayRoundExtended(Map<String, Object> p) {
        RoundRecord r = lastRound;
        lastRound = new RoundRecord(r.id(), r.teams(), r.durationSeconds(), r.openedMillis(), r.nonce(),
                r.extraSeconds() + ((Number) p.get("extraSeconds")).longValue(), false);
    }

    void replayRoundClosed() {
        RoundRecord r = lastRound;
        lastRound = new RoundRecord(r.id(), r.teams(), r.durationSeconds(), r.openedMillis(), r.nonce(), r.extraSeconds(), true);
    }

    /**
     * After the whole record is read: the last round becomes the current one. If it was still open,
     * it resumes for what is left. Wall time is the only clock that crosses a restart, and elapsed
     * time is at least what the record already shows, so a clock set back during the restart never
     * gives extra time (T30). The resume is written to the record.
     */
    void finishReplay() {
        RoundRecord r = lastRound;
        if (r == null) {
            return;
        }
        if (r.closed()) {
            round = Round.resume(r.id(), r.teams(), 0, r.nonce(), clock);
            round.close();
            return;
        }
        long elapsed = Math.max(clock.wallMillis(), lastMillis) - r.openedMillis();
        long remaining = Math.max(0, (r.durationSeconds() + r.extraSeconds()) * 1000 - elapsed);
        round = Round.resume(r.id(), r.teams(), remaining, r.nonce(), clock);
        record.append("round-resumed", Map.of("roundId", r.id(), "remainingMillis", remaining));
    }
}
