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

    /** One evaluation of the round: the team, its state in a word or two, the detail, and the tone of the state. */
    record Row(String team, String state, String detail, Tone tone) {}

    static Chip connectionChip(boolean connected, String host) {
        return connected ? new Chip("Connected to " + host, Tone.OK) : new Chip("Not connected", Tone.IDLE);
    }

    static Chip enrollmentChip(Optional<String> judgeId) {
        return enrollmentChip(judgeId, tn.fss.ferforge.common.space.SpaceIds.MAIN);
    }

    /** Names the organizer's space too, when it is not the server owner's. */
    static Chip enrollmentChip(Optional<String> judgeId, String spaceId) {
        String where = tn.fss.ferforge.common.space.SpaceIds.MAIN.equals(spaceId) ? "" : " in space " + spaceId;
        return judgeId.map(id -> new Chip("Enrolled as " + id + where, Tone.OK)).orElse(new Chip("Not enrolled", Tone.WARN));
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

    /** One row per evaluation of this round, oldest first. */
    static List<Row> rows(List<Outbox.Entry> entries, String roundId, Map<String, String> teamNames) {
        List<Row> rows = new ArrayList<>();
        for (Outbox.Entry e : entries) {
            if (!e.roundId().equals(roundId)) {
                continue;
            }
            String team = teamNames.getOrDefault(e.teamId(), e.teamId());
            rows.add(switch (e.state()) {
                case WAITING -> new Row(team, "Waiting", "Not sent yet" + (e.tries() > 0 ? " (" + tries(e.tries()) + " so far)" : ""), tone(e.state()));
                case RECEIVED -> new Row(team, "Received", "Record entry #" + e.receipt().position() + ", receipt verified", tone(e.state()));
                case REFUSED -> new Row(team, "Refused", e.reason(), tone(e.state()));
                case UNVERIFIED -> new Row(team, "Not verified", "The server's answer could not be verified; tell the organizer", tone(e.state()));
            });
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
        return tn.fss.ferforge.ui.Durations.left(Math.max(0, millis) / 1000); // a round of days reads "6 d 23:59"
    }

    private static String tries(int tries) {
        return tries == 1 ? "1 try" : tries + " tries";
    }
}
