package tn.fss.ferforge.server.core;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import tn.fss.ferforge.common.dto.CommandResult;
import tn.fss.ferforge.common.dto.Grid;
import tn.fss.ferforge.common.dto.SignedCommand;
import tn.fss.ferforge.common.grid.Grids;
import tn.fss.ferforge.common.json.CanonicalJson;
import tn.fss.ferforge.common.score.CommandPayload;
import tn.fss.ferforge.server.fairness.AssignmentPlanner;

/**
 * Runs the organizer's signed commands (design F1, threat model T15, T24; ASVS v5.0.0-8.2.1,
 * 8.3.1). A command must carry the organizer's signature and a number above every number used
 * before; the same last command sent again gets its first answer and changes nothing. Arguments
 * come from the network, so a missing or mistyped one is a refusal, never a crash. Not
 * thread-safe on its own: the engine's lock guards it.
 */
final class OrganizerCommands {

    private record LastCommand(long seq, String name, String argsJson, CommandResult result) {}

    /** Event, team, judge and round ids: names the organizer types, short and plain. */
    /** A round lasts at most 30 days: a peer review stays open about a week. */
    static final int MAX_ROUND_SECONDS = 30 * 86_400;

    private static final Pattern NAME_ID = Pattern.compile("[A-Za-z0-9-]{1,32}");

    /** A SHA-256 fingerprint in hex. */
    private static final Pattern FINGERPRINT = Pattern.compile("[0-9a-f]{64}");

    private final Enrollment enrollment;
    private final EventState state;
    private final Scoring scoring;
    private final Ranking ranking;
    private final RankingChoices choices;
    private final Digests digests;
    private final Clock clock;
    private final RecordWriter record;
    private final SpaceRegistry spaces; // null except in the main space
    private final java.security.SecureRandom random = new java.security.SecureRandom();
    private long lastSeq;
    private LastCommand lastCommand;

    OrganizerCommands(Enrollment enrollment, EventState state, Scoring scoring, Ranking ranking, RankingChoices choices,
                      Digests digests, Clock clock, RecordWriter record, SpaceRegistry spaces) {
        this.spaces = spaces;
        this.enrollment = enrollment;
        this.state = state;
        this.scoring = scoring;
        this.ranking = ranking;
        this.choices = choices;
        this.digests = digests;
        this.clock = clock;
        this.record = record;
    }

    /** While the record is read at start: the highest command number already used. */
    void noteSeq(long seq) {
        lastSeq = Math.max(lastSeq, seq);
    }

    CommandResult run(SignedCommand command) {
        Optional<String> organizerKey = enrollment.organizerKey();
        if (organizerKey.isEmpty()) {
            return CommandResult.refused("no organizer yet");
        }
        if (command == null || command.name() == null || command.argsJson() == null || command.signature() == null
                || command.argsJson().length() > 200_000) {
            return CommandResult.refused("malformed command");
        }
        if (!CommandPayload.verify(command, organizerKey.get())) {
            return CommandResult.refused("bad signature");
        }
        if (lastCommand != null && command.seq() == lastCommand.seq() && command.name().equals(lastCommand.name())
                && command.argsJson().equals(lastCommand.argsJson())) {
            return lastCommand.result(); // the first answer was lost: same answer, nothing changes (T24)
        }
        if (command.seq() <= lastSeq) {
            return command.seq() == lastSeq && lastCommand == null
                    ? CommandResult.refused("command already applied before the restart")
                    : CommandResult.refused("command number already used");
        }
        Map<String, Object> args;
        try {
            args = CanonicalJson.read(command.argsJson());
        } catch (IllegalArgumentException e) {
            return CommandResult.refused("arguments are not a JSON object");
        }
        CommandResult result;
        record.beginCommand(command); // every record this command writes carries it (T44)
        try {
            result = switch (command.name()) {
                case "create-event" -> createEvent(args, command.seq());
                case "end-event" -> endEvent(args, command.seq());
                case "create-space" -> createSpace(args, command.seq());
                case "issue-codes" -> issueCodes(args, command.seq());
                case "revoke-code" -> revokeCode(args, command.seq());
                case "set-on-time" -> setOnTime(args, command.seq());
                case "open-round" -> openRound(args, command.seq());
                case "extend-round" -> extendRound(args, command.seq());
                case "close-round" -> closeRound(args, command.seq());
                case "status" -> status();
                case "progress" -> progress();
                case "presence" -> CommandResult.done("presence", Map.of()); // the picture is added outside the lock
                case "reviews" -> reviews();
                case "plan" -> plan(args);
                case "fairness" -> fairness(args);
                case "summary" -> fairness(args); // the same check: a known round
                case "choose-ranking" -> chooseRanking(args, command.seq());
                case "digest" -> digest(args);
                case "approve-digest" -> approveDigest(args, command.seq());
                default -> CommandResult.refused("unknown command");
            };
        } catch (Refusal | IllegalArgumentException e) {
            result = CommandResult.refused(e.getMessage());
        } catch (ClassCastException | NullPointerException e) {
            result = CommandResult.refused("an argument is missing or has the wrong type");
        } finally {
            record.endCommand();
        }
        if (result.ok()) {
            lastSeq = command.seq();
            lastCommand = new LastCommand(command.seq(), command.name(), command.argsJson(), result);
        }
        return result;
    }

    @SuppressWarnings("unchecked")
    private CommandResult createEvent(Map<String, Object> args, long seq) {
        if (state.event() != null) {
            throw new Refusal("an event already exists; finish it first (end-event)");
        }
        String eventId = id(args.get("eventId"), "event id");
        String title = text(args.get("title"), "title", 120);
        Object teamList = args.get("teams");
        if (!(teamList instanceof List<?> teams) || teams.isEmpty() || teams.size() > 200) {
            throw new Refusal("teams must be a list of 1 to 200 teams");
        }
        Set<String> seen = new HashSet<>();
        List<Map<String, Object>> clean = new ArrayList<>();
        for (Object item : teams) {
            Map<String, Object> team = (Map<String, Object>) item;
            String teamId = id(team.get("id"), "team id");
            if (!seen.add(teamId)) {
                throw new Refusal("the team id " + teamId + " is used twice");
            }
            clean.add(Map.of("id", teamId, "name", text(team.get("name"), "team name", 80),
                    "onTime", !Boolean.FALSE.equals(team.get("onTime"))));
        }
        Grid grid = Grids.fromMap((Map<String, Object>) args.get("grid"));
        state.create(Map.of("seq", seq, "eventId", eventId, "title", title, "teams", clean, "grid", Grids.toMap(grid)));
        return CommandResult.done("event " + eventId + " created with " + clean.size() + " teams", Map.of());
    }

    /**
     * The server owner gives another organizer a space of their own (a tenant). Only the main space's
     * organizer can. The record keeps the space and the fingerprint of the one-time organizer code;
     * the code is answered once and never stored.
     */
    private CommandResult createSpace(Map<String, Object> args, long seq) {
        if (spaces == null) {
            throw new Refusal("only the server owner's space can create spaces");
        }
        if (!(args.get("spaceId") instanceof String spaceId) || !tn.fss.ferforge.common.space.SpaceIds.valid(spaceId)) {
            throw new Refusal("space id must be 1 to 20 lower-case letters, digits or -, not starting or ending with -");
        }
        if (tn.fss.ferforge.common.space.SpaceIds.MAIN.equals(spaceId) || spaces.exists(spaceId)) {
            throw new Refusal("the space " + spaceId + " exists already");
        }
        String title = text(args.get("title"), "title", 120);
        String code = Codes.newCode(random);
        String hash = Codes.hash(code);
        record.append("space-created", Map.of("seq", seq, "spaceId", spaceId, "title", title, "organizerCodeHash", hash));
        spaces.open(spaceId, title, hash);
        return CommandResult.done("space " + spaceId + " created; its organizer code is shown only now",
                Map.of("spaceId", spaceId, "organizerCode", code));
    }

    private CommandResult endEvent(Map<String, Object> args, long seq) {
        String title = state.requireEvent().title();
        String reason = text(args.get("reason"), "reason", 200);
        Journal.Entry entry = state.end(reason, seq);
        enrollment.endEvent();
        ranking.publishEmpty(entry.position());
        return CommandResult.done("event \"" + title + "\" finished; its record stays; a new event can be created", Map.of());
    }

    @SuppressWarnings("unchecked")
    private CommandResult issueCodes(Map<String, Object> args, long seq) {
        EventState.EventInfo event = state.requireEvent();
        Object judgeList = args.get("judges");
        if (!(judgeList instanceof List<?> wanted) || wanted.isEmpty() || wanted.size() > 200) {
            throw new Refusal("judges must be a list of 1 to 200 judges");
        }
        int hours = args.get("validityHours") == null ? 24 : number(args.get("validityHours"), "validity in hours", 1, 720);
        List<String[]> plan = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Object item : wanted) { // every judge is checked before any code is issued: all or nothing
            Map<String, Object> judge = (Map<String, Object>) item;
            String judgeId = id(judge.get("judgeId"), "judge id");
            String ownTeam = judge.get("ownTeam") == null || "".equals(judge.get("ownTeam")) ? "" : id(judge.get("ownTeam"), "own team");
            if (!ownTeam.isEmpty() && !event.teams().containsKey(ownTeam)) {
                throw new Refusal("unknown team " + ownTeam);
            }
            if (!seen.add(judgeId)) {
                throw new Refusal("judge " + judgeId + " already has a code or is enrolled");
            }
            enrollment.checkCanIssue(judgeId);
            plan.add(new String[] {judgeId, ownTeam});
        }
        long expiresAt = clock.wallMillis() + hours * 3_600_000L;
        Map<String, String> shownOnce = new LinkedHashMap<>();
        for (String[] judge : plan) {
            shownOnce.put(judge[0], enrollment.issue(judge[0], judge[1], expiresAt, seq));
        }
        return CommandResult.done(plan.size() + " codes issued, valid " + hours + " h; they are shown only now", shownOnce);
    }

    private CommandResult revokeCode(Map<String, Object> args, long seq) {
        String judgeId = id(args.get("judgeId"), "judge id");
        enrollment.revoke(judgeId, seq);
        return CommandResult.done("code of " + judgeId + " revoked", Map.of());
    }

    private CommandResult setOnTime(Map<String, Object> args, long seq) {
        EventState.EventInfo event = state.requireEvent();
        String teamId = id(args.get("teamId"), "team id");
        if (!event.teams().containsKey(teamId) || !(args.get("onTime") instanceof Boolean onTime)) {
            throw new Refusal("give a known team id and onTime true or false");
        }
        Journal.Entry entry = state.setOnTime(teamId, onTime, seq);
        publishRanking(entry);
        return CommandResult.done(teamId + (onTime ? " is on time" : " is late"), Map.of());
    }

    private CommandResult openRound(Map<String, Object> args, long seq) {
        EventState.EventInfo event = state.requireEvent();
        if (state.roundOpen()) {
            throw new Refusal("round " + state.round().id() + " is still open");
        }
        String roundId = id(args.get("roundId"), "round id");
        if (state.roundIdUsed(roundId)) {
            throw new Refusal("round id " + roundId + " was already used in this record; use " + state.nextRoundId());
        }
        int seconds = number(args.get("durationSeconds"), "duration in seconds", 10, MAX_ROUND_SECONDS);
        List<String> teams = roundTeams(event, args.get("teams"));
        // checked before anything is written: a plan that cannot be made leaves the round closed (F9, T58)
        Map<String, List<String>> plan = Map.of();
        String design;
        if (args.get("reviewersPerTeam") != null) {
            int k = number(args.get("reviewersPerTeam"), "reviewers per team", 1, 50);
            plan = AssignmentPlanner.plan(teams, enrolledJudges(), k).teamsByJudge();
            design = "connected, " + k + " reviewers per team";
        } else {
            design = designWithoutPlan(teams);
        }
        Journal.Entry entry = state.openRound(roundId, teams, seconds, seq, plan);
        publishRanking(entry);
        return CommandResult.done("round " + roundId + " open for " + seconds + " s",
                Map.of("nonce", state.round().nonce(), "design", design));
    }

    /** A preview of the plan for k reviewers per team (design F9): it writes nothing. */
    private CommandResult plan(Map<String, Object> args) {
        EventState.EventInfo event = state.requireEvent();
        int k = number(args.get("reviewersPerTeam"), "reviewers per team", 1, 50);
        List<String> teams = roundTeams(event, args.get("teams"));
        AssignmentPlanner.Plan plan = AssignmentPlanner.plan(teams, enrolledJudges(), k);
        Map<String, String> data = new LinkedHashMap<>();
        plan.teamsByJudge().forEach((judge, list) -> data.put(judge, String.join(" ", list)));
        data.put("design", "connected, " + k + " reviewers per team");
        return CommandResult.done("plan for " + teams.size() + " teams and " + plan.teamsByJudge().size() + " judges", data);
    }

    /** Only checks the command: the analysis runs after the engine's lock is free ({@code FairnessService}). */
    private CommandResult fairness(Map<String, Object> args) {
        String roundId = id(args.get("roundId"), "round id");
        if (!state.roundInEvent(roundId)) {
            throw new Refusal("unknown round " + roundId);
        }
        return CommandResult.done("round " + roundId, Map.of("roundId", roundId));
    }

    private CommandResult chooseRanking(Map<String, Object> args, long seq) {
        String roundId = id(args.get("roundId"), "round id");
        if (!(args.get("reportHash") instanceof String hash) || !FINGERPRINT.matcher(hash).matches()) {
            throw new Refusal("give the report's fingerprint (64 letters and digits)");
        }
        String chosen = text(args.get("ranking"), "ranking", 20);
        choices.choose(roundId, chosen, hash, text(args.get("reason"), "reason", 200), seq);
        return CommandResult.done("the " + chosen + " ranking counts for round " + roundId, Map.of());
    }

    /** Checks a digest request; the AI drafts it outside the engine's lock (design F14 b). */
    private CommandResult digest(Map<String, Object> args) {
        String roundId = id(args.get("roundId"), "round id");
        String teamId = id(args.get("teamId"), "team id");
        digests.checkDraftable(roundId, teamId);
        return CommandResult.done("digest of team " + teamId + " in round " + roundId, Map.of("roundId", roundId, "teamId", teamId));
    }

    private CommandResult approveDigest(Map<String, Object> args, long seq) {
        String roundId = id(args.get("roundId"), "round id");
        String teamId = id(args.get("teamId"), "team id");
        if (!(args.get("digestHash") instanceof String hash) || !FINGERPRINT.matcher(hash).matches()) {
            throw new Refusal("give the digest's fingerprint (64 letters and digits)");
        }
        digests.approve(roundId, teamId, hash, seq);
        return CommandResult.done("the digest of team " + teamId + " in round " + roundId + " is approved", Map.of());
    }

    /** The round's teams: all of the event's, or the ones listed, each known and once. */
    @SuppressWarnings("unchecked")
    private static List<String> roundTeams(EventState.EventInfo event, Object listed) {
        List<String> teams = new ArrayList<>();
        if (listed == null) {
            teams.addAll(event.teams().keySet());
            return teams;
        }
        for (Object t : (List<Object>) listed) {
            String teamId = id(t, "team id");
            if (!event.teams().containsKey(teamId) || teams.contains(teamId)) {
                throw new Refusal("unknown or repeated team " + teamId);
            }
            teams.add(teamId);
        }
        if (teams.isEmpty()) {
            throw new Refusal("a round needs at least one team");
        }
        return teams;
    }

    /** Enrolled judges and their own teams, in id order, so the same judges always give the same plan. */
    private Map<String, String> enrolledJudges() {
        Map<String, String> judges = new LinkedHashMap<>();
        enrollment.judgeIds().stream().sorted().forEach(id -> judges.put(id, enrollment.judge(id).orElseThrow().ownTeam()));
        return judges;
    }

    /** Whether every judge reviewing every team but their own links all judges and teams (T58). */
    private String designWithoutPlan(List<String> teams) {
        Map<String, String> judges = enrolledJudges();
        if (judges.isEmpty()) {
            return "no judges enrolled yet";
        }
        Map<String, List<String>> everyone = new LinkedHashMap<>();
        judges.forEach((judge, own) -> everyone.put(judge, teams.stream().filter(team -> !team.equals(own)).toList()));
        int groups = AssignmentPlanner.groups(everyone, teams);
        return groups == 1 ? "connected"
                : "not connected: " + groups + " groups; the fairness analysis will show raw scores only";
    }

    private CommandResult extendRound(Map<String, Object> args, long seq) {
        String roundId = id(args.get("roundId"), "round id");
        int extra = number(args.get("extraSeconds"), "extra seconds", 1, MAX_ROUND_SECONDS);
        state.extend(roundId, extra, text(args.get("reason"), "reason", 200), seq);
        return CommandResult.done("round " + roundId + " extended by " + extra + " s", Map.of());
    }

    private CommandResult closeRound(Map<String, Object> args, long seq) {
        String roundId = id(args.get("roundId"), "round id");
        publishRanking(state.close(roundId, seq));
        return CommandResult.done("round " + roundId + " closed", Map.of());
    }

    /** Before the first round there is no ranking to show; the change is recorded all the same. */
    private void publishRanking(Journal.Entry entry) {
        Round round = state.round();
        if (round != null) {
            ranking.publish(entry.position(), scoring.totalsOf(round.id()));
        }
    }

    private CommandResult status() {
        EventState.EventInfo event = state.event();
        Round round = state.round();
        Map<String, String> data = new LinkedHashMap<>();
        data.put("event", event == null ? "" : event.title());
        data.put("grid", event == null ? "" : event.grid().id());
        data.put("teams", String.valueOf(event == null ? 0 : event.teams().size()));
        if (event != null) { // the console lists them by name (design F17)
            event.teams().forEach((id, team) -> data.put("team:" + id, team.name()));
        }
        if (spaces != null) { // the owner's console lists the spaces it created
            spaces.titles().forEach((id, title) -> data.put("space:" + id, title));
        }
        data.put("codesIssued", String.valueOf(enrollment.codesIssued()));
        data.put("judgesEnrolled", String.valueOf(enrollment.judges().size()));
        data.put("round", round == null ? "" : round.id());
        data.put("nextRoundId", state.nextRoundId());
        data.put("roundOpen", String.valueOf(state.roundOpen()));
        data.put("secondsLeft", String.valueOf(round == null ? 0 : round.remainingMillis(clock) / 1000));
        if (round != null) {
            long expected = 0;
            for (String judgeId : enrollment.judgeIds()) {
                expected += state.owedBy(judgeId, enrollment.judge(judgeId).orElseThrow().ownTeam()).size();
            }
            long done = scoring.evaluationsIn(round.id());
            data.put("rankingChosen", choices.chosen(round.id()));
            data.put("evaluations", String.valueOf(done));
            data.put("missing", String.valueOf(Math.max(0, expected - done)));
        }
        return CommandResult.done("status", data);
    }

    /**
     * Who reviewed whom, for the organizer only (to grade a peer review, or to read a jury's work):
     * one line per evaluation of the current event, by reviewer, with their own team, the team they
     * scored, the marks and the words. Teams and the public never get this: their views drop the
     * reviewer's id. Each line is canonical JSON under "review:NNNN", in reviewer, round and team order.
     */
    private CommandResult reviews() {
        EventState.EventInfo event = state.requireEvent();
        java.util.List<tn.fss.ferforge.common.dto.SignedScore> scores = new ArrayList<>(scoring.accepted(state::roundInEvent));
        scores.sort(java.util.Comparator.comparing(tn.fss.ferforge.common.dto.SignedScore::judgeId)
                .thenComparing(tn.fss.ferforge.common.dto.SignedScore::roundId).thenComparing(tn.fss.ferforge.common.dto.SignedScore::teamId));
        Map<String, String> data = new LinkedHashMap<>();
        int n = 0;
        for (tn.fss.ferforge.common.dto.SignedScore s : scores) {
            String ownTeam = enrollment.judge(s.judgeId()).map(Enrollment.Judge::ownTeam).orElse("");
            Map<String, Object> line = new LinkedHashMap<>();
            line.put("reviewer", s.judgeId());
            line.put("ownTeam", ownTeam);
            line.put("ownTeamName", ownTeam.isEmpty() || !event.teams().containsKey(ownTeam) ? "" : event.teams().get(ownTeam).name());
            line.put("round", s.roundId());
            line.put("team", s.teamId());
            line.put("teamName", event.teams().containsKey(s.teamId()) ? event.teams().get(s.teamId()).name() : s.teamId());
            line.put("totalTenths", s.marksTotalTenths() + event.grid().bonusTenths(s.feedback().bonus().size()));
            line.put("marks", s.marks());
            line.put("comments", s.feedback().comments() == null ? Map.of() : s.feedback().comments());
            line.put("works", s.feedback().works() == null ? "" : s.feedback().works());
            line.put("improve", s.feedback().improve() == null ? "" : s.feedback().improve());
            line.put("bonus", s.feedback().bonus() == null ? Map.of() : s.feedback().bonus());
            data.put(String.format(java.util.Locale.ROOT, "review:%04d", ++n), tn.fss.ferforge.common.json.CanonicalJson.write(line));
        }
        return CommandResult.done(n + " evaluations in this event", data);
    }

    /** For the console (F17): per enrolled judge, evaluations done and owed in the current round (the plan's teams, or all but their own). */
    private CommandResult progress() {
        Round round = state.round();
        if (round == null) {
            return CommandResult.done("no round yet", Map.of());
        }
        Map<String, String> data = new LinkedHashMap<>();
        for (String judgeId : enrollment.judgeIds()) {
            long owed = state.owedBy(judgeId, enrollment.judge(judgeId).orElseThrow().ownTeam()).size();
            data.put(judgeId, scoring.evaluationsBy(round.id(), judgeId) + "/" + owed);
        }
        return CommandResult.done("round " + round.id(), data);
    }

    private static String id(Object value, String what) {
        if (!(value instanceof String s) || !NAME_ID.matcher(s).matches()) {
            throw new IllegalArgumentException(what + " must be 1 to 32 letters, digits or -");
        }
        return s;
    }

    private static String text(Object value, String what, int max) {
        if (!(value instanceof String s) || s.isBlank() || s.length() > max
                || EvaluationRules.hasControlCharacters(s, false)) {
            throw new IllegalArgumentException(what + " must be a line of 1 to " + max + " characters");
        }
        return s.strip();
    }

    private static int number(Object value, String what, int min, int max) {
        if (!(value instanceof Integer n) || n < min || n > max) {
            throw new IllegalArgumentException(what + " must be a whole number from " + min + " to " + max);
        }
        return n;
    }
}
