package tn.fss.ferforge.judge;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * What the judge's window says about the outbox (design F5, F18; threat model T34): one line per
 * evaluation of the round, a mark next to each team already evaluated, and a red warning while an
 * evaluation still waits near the close or while the server cannot be reached.
 */
final class JudgeStatus {

    /** The warning starts this long before the close while an evaluation still waits. */
    static final long WARN_BEFORE_CLOSE_MILLIS = 120_000;

    private JudgeStatus() {}

    /** One line per evaluation of this round, oldest first. */
    static List<String> lines(List<Outbox.Entry> entries, String roundId, Map<String, String> teamNames) {
        List<String> lines = new ArrayList<>();
        for (Outbox.Entry e : entries) {
            if (!e.roundId().equals(roundId)) {
                continue;
            }
            String team = teamNames.getOrDefault(e.teamId(), e.teamId());
            lines.add(switch (e.state()) {
                case WAITING -> team + ": waiting to be sent" + (e.tries() > 0 ? " (" + tries(e.tries()) + " so far)" : "");
                case RECEIVED -> team + ": received, record entry #" + e.receipt().position() + ", receipt verified";
                case REFUSED -> team + ": refused: " + e.reason();
                case UNVERIFIED -> team + ": the server's answer could not be verified; tell the organizer";
            });
        }
        return lines;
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
