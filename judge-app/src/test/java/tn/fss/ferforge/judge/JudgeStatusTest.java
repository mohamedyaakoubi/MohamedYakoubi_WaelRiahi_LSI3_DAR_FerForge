package tn.fss.ferforge.judge;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import tn.fss.ferforge.common.dto.Receipt;
import tn.fss.ferforge.ui.Tone;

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
    void eachEvaluationOfTheRoundHasARowThatSaysWhereItIs() {
        List<Outbox.Entry> entries = List.of(entry("team-a", "R1", Outbox.State.RECEIVED, 1, ""),
                entry("team-b", "R1", Outbox.State.WAITING, 0, ""), entry("team-c", "R1", Outbox.State.WAITING, 3, ""),
                entry("team-d", "R1", Outbox.State.REFUSED, 1, "round closed"),
                entry("team-a", "R0", Outbox.State.RECEIVED, 1, ""), entry("team-x", "R1", Outbox.State.UNVERIFIED, 1, "why"));
        assertEquals(List.of(new JudgeStatus.Row("Team A", "Received", "Record entry #12, receipt verified", Tone.OK),
                new JudgeStatus.Row("Team B", "Waiting", "Not sent yet", Tone.INFO),
                new JudgeStatus.Row("Team C", "Waiting", "Not sent yet (3 tries so far)", Tone.INFO),
                new JudgeStatus.Row("Team D", "Refused", "round closed", Tone.BAD),
                new JudgeStatus.Row("team-x", "Not verified", "The server's answer could not be verified; tell the organizer", Tone.BAD)),
                JudgeStatus.rows(entries, "R1", NAMES));
        assertEquals("Not sent yet (1 try so far)",
                JudgeStatus.rows(List.of(entry("team-b", "R1", Outbox.State.WAITING, 1, "")), "R1", NAMES).get(0).detail());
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

    @Test
    void theHeaderChipsSayWhereTheJudgeStands() {
        assertEquals(new JudgeStatus.Chip("Not connected", Tone.IDLE), JudgeStatus.connectionChip(false, "h"));
        assertEquals(new JudgeStatus.Chip("Connected to h", Tone.OK), JudgeStatus.connectionChip(true, "h"));
        assertEquals(new JudgeStatus.Chip("Not enrolled", Tone.WARN), JudgeStatus.enrollmentChip(Optional.empty()));
        assertEquals(new JudgeStatus.Chip("Enrolled as j1", Tone.OK), JudgeStatus.enrollmentChip(Optional.of("j1")));
        assertEquals(new JudgeStatus.Chip("No round", Tone.IDLE), JudgeStatus.roundChip(false, "R1", true));
        assertEquals(new JudgeStatus.Chip("No round open yet", Tone.IDLE), JudgeStatus.roundChip(true, "", false));
        assertEquals(new JudgeStatus.Chip("Round R1 open", Tone.OK), JudgeStatus.roundChip(true, "R1", true));
        assertEquals(new JudgeStatus.Chip("Round R1 closed", Tone.WARN), JudgeStatus.roundChip(true, "R1", false));
    }

    @Test
    void theCountdownTurnsRedInTheLastTwoMinutes() {
        assertEquals("", JudgeStatus.countdown(false, true, 5000));
        assertEquals("1:05", JudgeStatus.countdown(true, true, 65_000));
        assertEquals("Round closed", JudgeStatus.countdown(true, false, 65_000));
        assertEquals(Tone.IDLE, JudgeStatus.countdownTone(true, 120_001));
        assertEquals(Tone.BAD, JudgeStatus.countdownTone(true, 120_000));
        assertEquals(Tone.IDLE, JudgeStatus.countdownTone(false, 1000));
    }

    @Test
    void eachEvaluationLineCarriesTheToneOfItsState() {
        List<Outbox.Entry> entries = List.of(entry("team-a", "R1", Outbox.State.RECEIVED, 1, ""),
                entry("team-b", "R1", Outbox.State.WAITING, 0, ""), entry("team-d", "R1", Outbox.State.REFUSED, 1, "x"),
                entry("team-c", "R1", Outbox.State.UNVERIFIED, 1, ""));
        assertEquals(List.of(Tone.OK, Tone.INFO, Tone.BAD, Tone.BAD),
                JudgeStatus.rows(entries, "R1", NAMES).stream().map(JudgeStatus.Row::tone).toList());
    }
}
