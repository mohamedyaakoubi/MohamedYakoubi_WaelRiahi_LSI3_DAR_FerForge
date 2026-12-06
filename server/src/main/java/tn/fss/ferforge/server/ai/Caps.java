package tn.fss.ferforge.server.ai;

/**
 * The AI spending caps, in dollars (F15): for all calls, for one day in UTC, for each judge, and for
 * the organizer. A call is made only if its worst case stays under every cap that applies to it.
 */
public record Caps(double totalUsd, double perDayUsd, double perJudgeUsd, double organizerUsd) {

    /** Who the organizer's calls are counted for; a judge id cannot contain a space. */
    public static final String ORGANIZER = "the organizer";

    public Caps {
        if (totalUsd < 0 || perDayUsd < 0 || perJudgeUsd < 0 || organizerUsd < 0) {
            throw new IllegalArgumentException("a cap cannot be negative");
        }
    }

    double capOf(String who) {
        return ORGANIZER.equals(who) ? organizerUsd : perJudgeUsd;
    }
}
