package tn.fss.ferforge.judge;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import tn.fss.ferforge.common.dto.Receipt;

/** F5, F18 and threat model T34: the judge always sees which evaluations the server has. */
class JudgeStatusTest {

    private static Outbox.Entry entry(String team, String round, Outbox.State state, int tries, String reason) {
        Receipt receipt = state == Outbox.State.RECEIVED || state == Outbox.State.UNVERIFIED
                ? new Receipt("s-" + team, true, "", 12, "h", 1, new byte[64]) : null;
        return new Outbox.Entry("s-" + team, round, team, state, null, receipt, reason, tries, 1);
    }

    private static final Map<String, String> NAMES = Map.of("team-a", "Team A", "team-b", "Team B", "team-c", "Team C",
            "team-d", "Team D");

    @Test
    void eachEvaluationOfTheRoundHasALineThatSaysWhereItIs() {
        List<Outbox.Entry> entries = List.of(entry("team-a", "R1", Outbox.State.RECEIVED, 1, ""),
                entry("team-b", "R1", Outbox.State.WAITING, 0, ""), entry("team-c", "R1", Outbox.State.WAITING, 3, ""),
                entry("team-d", "R1", Outbox.State.REFUSED, 1, "round closed"),
                entry("team-a", "R0", Outbox.State.RECEIVED, 1, ""), entry("team-x", "R1", Outbox.State.UNVERIFIED, 1, "why"));
        assertEquals(List.of("Team A: received, record entry #12, receipt verified", "Team B: waiting to be sent",
                "Team C: waiting to be sent (3 tries so far)", "Team D: refused: round closed",
                "team-x: the server's answer could not be verified; tell the organizer"),
                JudgeStatus.lines(entries, "R1", NAMES));
        assertEquals("Team B: waiting to be sent (1 try so far)",
                JudgeStatus.lines(List.of(entry("team-b", "R1", Outbox.State.WAITING, 1, "")), "R1", NAMES).get(0));
    }

    @Test
    void theTeamListMarksTeamsAlreadyEvaluated() {
        assertEquals("", JudgeStatus.teamMark(Optional.empty()));
        assertEquals(" (waiting)", JudgeStatus.teamMark(Optional.of(entry("team-a", "R1", Outbox.State.WAITING, 0, ""))));
        assertEquals(" (received)", JudgeStatus.teamMark(Optional.of(entry("team-a", "R1", Outbox.State.RECEIVED, 1, ""))));
        assertEquals(" (refused)", JudgeStatus.teamMark(Optional.of(entry("team-a", "R1", Outbox.State.REFUSED, 1, "x"))));
        assertEquals(" (check with the organizer)",
                JudgeStatus.teamMark(Optional.of(entry("team-a", "R1", Outbox.State.UNVERIFIED, 1, "x"))));
    }

    @Test
    void aWaitingEvaluationIsWarnedAboutNearTheCloseOrWhenTheServerCannotBeReached() {
        List<Outbox.Entry> one = List.of(entry("team-a", "R1", Outbox.State.WAITING, 2, ""));
        assertEquals("", JudgeStatus.warning(one, "R1", true, 121_000, ""), "plenty of time and the network works");
        assertEquals("1 evaluation is not received yet; the round closes in 2:00",
                JudgeStatus.warning(one, "R1", true, JudgeStatus.WARN_BEFORE_CLOSE_MILLIS, ""));
        assertEquals("1 evaluation is not received yet (the server cannot be reached); the round closes in 9:30",
                JudgeStatus.warning(one, "R1", true, 570_000, "the server cannot be reached"));
        List<Outbox.Entry> two = List.of(entry("team-a", "R1", Outbox.State.WAITING, 0, ""),
                entry("team-b", "R1", Outbox.State.WAITING, 0, ""));
        assertEquals("2 evaluations are not received, and the round is closed", JudgeStatus.warning(two, "R1", false, 0, ""));
        assertEquals("", JudgeStatus.warning(two, "R2", true, 10_000, ""), "another round's evaluations do not count");
    }

    @Test
    void anAnswerThatCouldNotBeVerifiedIsAlwaysWarnedAbout() {
        List<Outbox.Entry> entries = List.of(entry("team-a", "R1", Outbox.State.UNVERIFIED, 1, "x"),
                entry("team-b", "R1", Outbox.State.WAITING, 0, ""));
        assertEquals("1 evaluation got an answer that could not be verified: tell the organizer",
                JudgeStatus.warning(entries, "R1", true, 600_000, ""));
        assertEquals("2 evaluations got an answer that could not be verified: tell the organizer",
                JudgeStatus.warning(List.of(entry("team-a", "R1", Outbox.State.UNVERIFIED, 1, "x"),
                        entry("team-b", "R1", Outbox.State.UNVERIFIED, 1, "x")), "R1", true, 600_000, ""));
    }

    @Test
    void timeIsShownAsMinutesAndSeconds() {
        assertEquals("0:00", JudgeStatus.minutesAndSeconds(-5));
        assertEquals("0:59", JudgeStatus.minutesAndSeconds(59_999));
        assertEquals("12:05", JudgeStatus.minutesAndSeconds(725_000));
    }
}
