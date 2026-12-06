package tn.fss.ferforge.projector;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.LocalTime;
import org.junit.jupiter.api.Test;
import tn.fss.ferforge.ui.Tone;

/** F19 and threat model T37: the room always knows whether the ranking on the screen is live. */
class ProjectorStatusTest {

    private static final LocalTime ARRIVED = LocalTime.of(14, 2, 31);
    private static final LocalTime BROKE = LocalTime.of(14, 5, 10);

    @Test
    void beforeTheFirstRankingTheScreenSaysWhatItWaitsFor() {
        assertEquals("Connecting to the server", ProjectorStatus.footer(false, 0, null, null));
        assertEquals("Live: waiting for the first ranking", ProjectorStatus.footer(true, 0, null, null));
    }

    @Test
    void aLiveScreenSaysWhichUpdateItShows() {
        assertEquals("Live: update #17 at 14:02:31", ProjectorStatus.footer(true, 17, ARRIVED, null));
    }

    @Test
    void aBrokenConnectionSaysSinceWhenAndHowOldTheRankingIs() {
        assertEquals("Reconnecting since 14:05:10; showing update #17 at 14:02:31",
                ProjectorStatus.footer(false, 17, ARRIVED, BROKE));
        assertEquals("Connecting to the server; showing update #17 at 14:02:31",
                ProjectorStatus.footer(false, 17, ARRIVED, null));
    }

    @Test
    void onlyALiveScreenIsGreen() {
        assertEquals(Tone.OK, ProjectorStatus.tone(true));
        assertEquals(Tone.WARN, ProjectorStatus.tone(false));
    }
}
