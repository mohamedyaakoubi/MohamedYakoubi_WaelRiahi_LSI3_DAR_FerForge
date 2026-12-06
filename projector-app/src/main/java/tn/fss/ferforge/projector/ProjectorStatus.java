package tn.fss.ferforge.projector;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import tn.fss.ferforge.ui.Tone;

/**
 * The projector's footer (design F19, threat model T37): whether the screen is live, and how old
 * the ranking is while the broker cannot be reached, so an old ranking never looks live. Times are
 * the room's local time, for people reading the screen; no decision is made with them.
 */
final class ProjectorStatus {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");

    private ProjectorStatus() {}

    /**
     * @param connected         the subscription to the broker is up
     * @param lastSeq           the number of the ranking shown, 0 before the first one
     * @param lastUpdate        when that ranking arrived
     * @param disconnectedSince when the connection broke, or null
     */
    static String footer(boolean connected, long lastSeq, LocalTime lastUpdate, LocalTime disconnectedSince) {
        if (lastSeq == 0) {
            return connected ? "Live: waiting for the first ranking" : "Connecting to the server";
        }
        String shown = "update #" + lastSeq + " at " + TIME.format(lastUpdate);
        if (connected) {
            return "Live: " + shown;
        }
        return disconnectedSince == null ? "Connecting to the server; showing " + shown
                : "Reconnecting since " + TIME.format(disconnectedSince) + "; showing " + shown;
    }

    /** Green only while the room sees live data; anything else asks for a look. */
    static Tone tone(boolean connected) {
        return connected ? Tone.OK : Tone.WARN;
    }
}
