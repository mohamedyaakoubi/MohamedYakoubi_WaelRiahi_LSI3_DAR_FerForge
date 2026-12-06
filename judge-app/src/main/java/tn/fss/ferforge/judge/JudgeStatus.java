package tn.fss.ferforge.judge;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import tn.fss.ferforge.ui.Tone;

/**
 * What the judge's window says about the outbox (design F5, F18; threat model T34): one line per
 * evaluation of the round, a mark next to each team already evaluated, and a red warning while an
 * evaluation still waits near the close or while the server cannot be reached.
 */
final class JudgeStatus {

    /** The warning starts this long before the close while an evaluation still waits. */
    static final long WARN_BEFORE_CLOSE_MILLIS = 120_000;

    private JudgeStatus() {}

    /** A short status for a chip: the words, and a tone that only adds colour. */
    record Chip(String text, Tone tone) {}

    /** One evaluation line with the state it shows. */
    record Row(String text, Tone tone) {}

    static Chip connectionChip(boolean connected, String host) {
        return connected ? new Chip("Connected to " + host, Tone.OK) : new Chip("Not connected", Tone.IDLE);
    }

    static Chip enrollmentChip(Optional<String> judgeId) {
        return judgeId.map(id -> new Chip("Enrolled as " + id, Tone.OK)).orElse(new Chip("Not enrolled", Tone.WARN));
    }

    static Chip roundChip(boolean connected, String roundId, boolean open) {
        if (!connected) {
            return new Chip("No round", Tone.IDLE);
        }
        if (roundId.isEmpty()) {
            return new Chip("No round open yet", Tone.IDLE);
        }
        return open ? new Chip("Round " + roundId + " open", Tone.OK) : new Chip("Round " + roundId + " closed", Tone.WARN);
    }

    /** The big countdown text: empty before any round, "Round closed" after the close. */
    static String countdown(boolean hasRound, boolean open, long millisLeft) {
        return !hasRound ? "" : open ? minutesAndSeconds(millisLeft) : "Round closed";
    }

    /** The countdown turns red in the last two minutes, the same limit as the warning. */
    static Tone countdownTone(boolean open, long millisLeft) {
        return open && millisLeft <= WARN_BEFORE_CLOSE_MILLIS ? Tone.BAD : Tone.IDLE;
    }

    static Tone tone(Outbox.State state) {
        return switch (state) {
            case WAITING -> Tone.INFO;
            case RECEIVED -> Tone.OK;
            case REFUSED, UNVERIFIED -> Tone.BAD;
        };
    }

    /** One line per evaluation of this round, oldest first. */
    static List<String> lines(List<Outbox.Entry> entries, String roundId, Map<String, String> teamNames) {
        return rows(entries, roundId, teamNames).stream().map(Row::text).toList();
    }

    /** The same lines, each with the tone of its state. */
    static List<Row> rows(List<Outbox.Entry> entries, String roundId, Map<String, String> teamNames) {
        List<Row> rows = new ArrayList<>();
        for (Outbox.Entry e : entries) {
            if (!e.roundId().equals(roundId)) {
                continue;
            }
            String team = teamNames.getOrDefault(e.teamId(), e.teamId());
            String text = switch (e.state()) {
                case WAITING -> team + ": waiting to be sent" + (e.tries() > 0 ? " (" + tries(e.tries()) + " so far)" : "");
                case RECEIVED -> team + ": received, record entry #" + e.receipt().position() + ", receipt verified";
                case REFUSED -> team + ": refused: " + e.reason();
                case UNVERIFIED -> team + ": the server's answer could not be verified; tell the organizer";
            };
            rows.add(new Row(text, tone(e.state())));
        }
        return rows;
    }

    /** The mark shown after a team's name in the team list. */
    static String teamMark(Optional<Outbox.Entry> latest) {
        return latest.map(e -> switch (e.state()) {
            case WAITING -> " (waiting)";
            case RECEIVED -> " (received)";
            case REFUSED -> " (refused)";
            case UNVERIFIED -> " (check with the organizer)";
        }).orElse("");
    }

    /** The red warning, or empty when there is nothing to warn about. */
    static String warning(List<Outbox.Entry> entries, String roundId, boolean roundOpen, long millisLeft, String deliveryProblem) {
        long waiting = entries.stream().filter(e -> e.roundId().equals(roundId) && e.state() == Outbox.State.WAITING).count();
        long unverified = entries.stream().filter(e -> e.roundId().equals(roundId) && e.state() == Outbox.State.UNVERIFIED).count();
        if (unverified > 0) {
            return (unverified == 1 ? "1 evaluation got" : unverified + " evaluations got")
                    + " an answer that could not be verified: tell the organizer";
        }
        if (waiting == 0) {
            return "";
        }
        String what = waiting == 1 ? "1 evaluation is" : waiting + " evaluations are";
        if (!roundOpen) {
            return what + " not received, and the round is closed";
        }
        String close = "the round closes in " + minutesAndSeconds(millisLeft);
        if (!deliveryProblem.isEmpty()) {
            return what + " not received yet (" + deliveryProblem + "); " + close;
        }
        return millisLeft <= WARN_BEFORE_CLOSE_MILLIS ? what + " not received yet; " + close : "";
    }

    static String minutesAndSeconds(long millis) {
        long seconds = Math.max(0, millis) / 1000;
        return String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
    }

    private static String tries(int tries) {
        return tries == 1 ? "1 try" : tries + " tries";
    }
}
