package tn.fss.ferforge.ui;

import java.util.Locale;

/** Time left in a round, short and readable: 4:05, then 2:04:05, then 3 d 02:04 for a round of days. */
public final class Durations {

    private Durations() {}

    public static String left(long seconds) {
        long s = Math.max(0, seconds);
        if (s < 3_600) {
            return String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60);
        }
        if (s < 86_400) {
            return String.format(Locale.ROOT, "%d:%02d:%02d", s / 3_600, s / 60 % 60, s % 60);
        }
        return String.format(Locale.ROOT, "%d d %02d:%02d", s / 86_400, s / 3_600 % 24, s / 60 % 60);
    }
}
