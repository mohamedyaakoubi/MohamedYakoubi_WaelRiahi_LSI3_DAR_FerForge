package tn.fss.ferforge.console;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import tn.fss.ferforge.common.dto.CommandResult;
import tn.fss.ferforge.messaging.PresenceEvent;
import tn.fss.ferforge.ui.Tone;

/**
 * What the organizer's console shows (design F7, F17): one line per judge with presence and
 * progress, a header with the event and the round, the heartbeats the server refused, and whether
 * what is on screen is live. Plain logic, so it is tested without a screen.
 */
final class ConsoleModel {

    /** One judge: here or not, and evaluations done out of those owed in the current round. */
    record JudgeLine(String judgeId, String presence, String progress) {}

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");

    private ConsoleModel() {}

    /** Judges online first, then the others; a judge known only from one side still gets a line. */
    static List<JudgeLine> lines(PresenceEvent presence, Map<String, String> progress) {
        Set<String> ids = new LinkedHashSet<>();
        presence.judges().forEach(j -> ids.add(j.judgeId()));
        ids.addAll(new TreeSet<>(progress.keySet()));
        Map<String, PresenceEvent.Judge> seen = presence.judges().stream()
                .collect(Collectors.toMap(PresenceEvent.Judge::judgeId, j -> j));
        List<JudgeLine> lines = new ArrayList<>();
        for (String id : ids) {
            PresenceEvent.Judge judge = seen.get(id);
            String here;
            if (judge == null || judge.secondsSinceLastSeen() < 0) {
                here = "never seen";
            } else if (judge.online()) {
                here = "here";
            } else {
                here = "away, last seen " + judge.secondsSinceLastSeen() + " s ago";
            }
            lines.add(new JudgeLine(id, here, progress.getOrDefault(id, "-")));
        }
        return lines;
    }

    /**
     * The header from the server's answer to "status". A refused answer carries no data, so it
     * would read "No event yet"; the refusal is shown instead (for example before enrolling).
     */
    static String header(CommandResult status) {
        return status.ok() ? header(status.data()) : "Refused: " + status.message();
    }

    /** The event, the round and the counts, from the server's status. */
    static String header(Map<String, String> status) {
        String event = status.getOrDefault("event", "");
        if (event.isEmpty()) {
            return "No event yet";
        }
        String round = status.getOrDefault("round", "");
        if (round.isEmpty()) {
            return event + ": no round yet";
        }
        long seconds = Long.parseLong(status.getOrDefault("secondsLeft", "0"));
        String state = Boolean.parseBoolean(status.getOrDefault("roundOpen", "false"))
                ? "open, " + tn.fss.ferforge.ui.Durations.left(seconds) + " left" : "closed";
        return event + ": round " + round + " " + state + "; " + status.getOrDefault("evaluations", "0") + " evaluations, "
                + status.getOrDefault("missing", "0") + " missing";
    }

    /** The event's teams, id to name, in id order, from the server's status ("team:ID" entries). */
    static Map<String, String> teams(Map<String, String> status) {
        Map<String, String> teams = new java.util.TreeMap<>();
        status.forEach((key, value) -> {
            if (key.startsWith("team:")) {
                teams.put(key.substring(5), value);
            }
        });
        return new java.util.LinkedHashMap<>(teams);
    }

    /** The fairness answer in plain lines: what was found, each flag, and what the report is based on. */
    static String fairnessText(CommandResult result) {
        if (!result.ok()) {
            return "Refused: " + result.message();
        }
        StringBuilder text = new StringBuilder(result.message()).append('\n');
        numbered(result.data(), "flag-").forEach(flag -> text.append("- ").append(flag).append('\n'));
        text.append("Based on ").append(result.data().getOrDefault("basedOnRecords", "?")).append(" record entries.");
        return text.toString();
    }

    private static final java.util.regex.Pattern CITED = java.util.regex.Pattern.compile("\\[([^\\]]+)\\]$");

    /** A drafted digest: each sentence with the comment it cites under it, so the organizer can check it. */
    static String digestText(CommandResult result) {
        if (!result.ok()) {
            return "Refused: " + result.message();
        }
        Map<String, String> data = result.data();
        StringBuilder text = new StringBuilder(result.message()).append('\n');
        if (!data.getOrDefault("label", "").isEmpty()) {
            text.append(data.get("label")).append('\n');
        }
        for (String sentence : numbered(data, "sentence-")) {
            text.append("\n- ").append(sentence).append('\n');
            java.util.regex.Matcher cited = CITED.matcher(sentence);
            if (cited.find() && data.containsKey("comment-" + cited.group(1))) {
                text.append("    from the comment: \"").append(data.get("comment-" + cited.group(1))).append("\"\n");
            }
        }
        if (!"0".equals(data.getOrDefault("dropped", "0"))) {
            text.append('\n').append(data.get("dropped")).append(" sentences were dropped: they cited no real comment.");
        }
        return text.toString().strip();
    }

    /** The plain-words summary of the fairness results, with its label. */
    static String summaryText(CommandResult result) {
        if (!result.ok()) {
            return "Refused: " + result.message();
        }
        String label = result.data().getOrDefault("label", "");
        return (label.isEmpty() ? "" : label + "\n\n") + result.data().getOrDefault("summary", result.message());
    }

    /** The values of "prefix1", "prefix2"... in number order. */
    private static List<String> numbered(Map<String, String> data, String prefix) {
        List<String> values = new ArrayList<>();
        for (int i = 1; data.containsKey(prefix + i); i++) {
            values.add(data.get(prefix + i));
        }
        return values;
    }

    /** The heartbeats the server refused, by reason, or empty when there were none (ASVS v5.0.0-16.3.3). */
    static String refused(Map<String, Long> dropped) {
        if (dropped.isEmpty()) {
            return "";
        }
        return "Refused heartbeats: " + new java.util.TreeMap<>(dropped).entrySet().stream()
                .map(e -> e.getValue() + " " + e.getKey()).collect(Collectors.joining(", "));
    }

    private static final String NO_ANSWER = "The server does not answer; trying again every 10 s";

    /** A failed call in plain words: a server that does not answer is not shown as a Java error. */
    static String problem(Exception e) {
        if (e instanceof java.rmi.RemoteException || e instanceof javax.naming.NamingException) {
            return NO_ANSWER;
        }
        return "Error: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
    }

    /** True for the line {@link #problem} shows when the server does not answer, which a later success clears. */
    static boolean isConnectionProblem(String shown) {
        return NO_ANSWER.equals(shown);
    }

    /** Whether the presence on screen is live, or since when the console is reconnecting. */
    static String connection(boolean connected, LocalTime disconnectedSince) {
        if (connected) {
            return "Live";
        }
        return disconnectedSince == null ? "Connecting to the server" : "Reconnecting since " + TIME.format(disconnectedSince);
    }

    /** The colour of a judge's presence text: here is good, away needs a look, never seen is quiet. */
    static Tone presenceTone(String presence) {
        if (presence.equals("here")) {
            return Tone.OK;
        }
        return presence.startsWith("away") ? Tone.WARN : Tone.IDLE;
    }

    /** The colour of the "live" text: only a live screen is green. */
    static Tone connectionTone(String shown) {
        return shown.equals("Live") ? Tone.OK : Tone.WARN;
    }
}
