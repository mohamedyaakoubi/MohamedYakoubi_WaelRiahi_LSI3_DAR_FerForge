package tn.fss.ferforge.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tn.fss.ferforge.common.dto.CommandResult;

/** F1, F2, F17, F21: the organizer fills forms, never a file; the console makes what the server accepts. */
class EventDraftTest {

    private static final Map<String, String> TEAMS = new LinkedHashMap<>();

    static {
        TEAMS.put("team-01", "Fer forgé");
        TEAMS.put("team-02", "Distributed chat");
    }

    @Test
    void bothShippedGridsLoadAndPassTheServersChecks() throws Exception {
        for (EventDraft.GridChoice choice : EventDraft.GRIDS) {
            assertTrue(EventDraft.grid(choice).containsKey("criteria"), choice.label());
        }
        assertEquals("dar-2026-peer-review", EventDraft.grid(EventDraft.GRIDS.get(0)).get("id"));
    }

    @Test
    void anEventIsMadeFromATitleAndOneTeamPerLine() {
        Map<String, Object> grid = Map.of("id", "g");
        Map<String, Object> args = EventDraft.createEvent("  DAR peer review 2026  ", "Fer forgé\n\n  Distributed chat \r\nRoom booking\n", grid);
        assertEquals("dar-peer-review-2026", args.get("eventId"));
        assertEquals("DAR peer review 2026", args.get("title"));
        assertEquals(List.of(Map.of("id", "team-01", "name", "Fer forgé", "onTime", true),
                Map.of("id", "team-02", "name", "Distributed chat", "onTime", true),
                Map.of("id", "team-03", "name", "Room booking", "onTime", true)), args.get("teams"));
        assertEquals(grid, args.get("grid"));
    }

    @Test
    void mistakesAreSaidBeforeAnythingIsSent() {
        assertEquals("type the event's title (at most 120 characters)",
                assertThrows(IllegalArgumentException.class, () -> EventDraft.createEvent(" ", "A", Map.of())).getMessage());
        assertEquals("type the teams, one per line",
                assertThrows(IllegalArgumentException.class, () -> EventDraft.createEvent("T", "\n  \n", Map.of())).getMessage());
        assertEquals("the team fer forgé is in the list twice",
                assertThrows(IllegalArgumentException.class, () -> EventDraft.teamNames("Fer forgé\nfer forgé")).getMessage());
        assertEquals("event", EventDraft.createEvent("***", "A", Map.of()).get("eventId"));
    }

    @Test
    void idsAreWhatTheServerAccepts() {
        assertEquals("fer-forge", EventDraft.id(" Fer forgé! "));
        assertEquals("rev-01", EventDraft.id("REV 01"));
        assertEquals(32, EventDraft.id("a very long name that goes on and on and on").length());
        assertTrue(EventDraft.id("a very long name that goes on and on and on").matches("[a-z0-9-]{1,32}"));
    }

    @Test
    void reviewersAreReadWithTheirOwnTeamByNameOrId() {
        assertEquals(List.of(new EventDraft.Reviewer("rev-01", "team-01"), new EventDraft.Reviewer("rev-02", "team-02"),
                new EventDraft.Reviewer("jury-1", "")),
                EventDraft.reviewers("rev-01, Fer forgé\n\nREV 02, team-02\njury-1\n", TEAMS));
        assertEquals("line 2: no team named Nowhere",
                assertThrows(IllegalArgumentException.class, () -> EventDraft.reviewers("a, team-01\nb, Nowhere", TEAMS)).getMessage());
        assertEquals("line 2: the reviewer a is in the list twice",
                assertThrows(IllegalArgumentException.class, () -> EventDraft.reviewers("a\nA", TEAMS)).getMessage());
    }

    @Test
    void theListCanBeFilledWithReviewersFromEachTeam() {
        String lines = EventDraft.reviewerLines(TEAMS, 2);
        assertEquals("team-01-r1, Fer forgé\nteam-01-r2, Fer forgé\nteam-02-r1, Distributed chat\nteam-02-r2, Distributed chat\n", lines);
        assertEquals(4, EventDraft.reviewers(lines, TEAMS).size());
    }

    @Test
    void codesAreAskedWithTheirTeamsAndValidity() {
        Map<String, Object> args = EventDraft.issueCodes(List.of(new EventDraft.Reviewer("a", "team-01"), new EventDraft.Reviewer("j", "")), 168);
        assertEquals(List.of(Map.of("judgeId", "a", "ownTeam", "team-01"), Map.of("judgeId", "j")), args.get("judges"));
        assertEquals(168, args.get("validityHours"));
        assertThrows(IllegalArgumentException.class, () -> EventDraft.issueCodes(List.of(new EventDraft.Reviewer("a", "")), 721));
    }

    @Test
    void aRoundLengthIsGivenInMinutesHoursOrDaysUpToThirty() {
        assertEquals(600, EventDraft.seconds("10", "minutes"));
        assertEquals(7 * 86_400, EventDraft.seconds(" 7 ", "days"));
        assertEquals(30 * 86_400, EventDraft.seconds("720", "hours"));
        assertThrows(IllegalArgumentException.class, () -> EventDraft.seconds("31", "days"));
        assertThrows(IllegalArgumentException.class, () -> EventDraft.seconds("0", "hours"));
        assertThrows(IllegalArgumentException.class, () -> EventDraft.seconds("a week", "days"));
    }

    @Test
    void theConsoleReadsTheTeamsAndTheResultsInPlainLines() {
        assertEquals(new LinkedHashMap<>(Map.of("team-01", "A", "team-02", "B")),
                ConsoleModel.teams(Map.of("event", "E", "team:team-02", "B", "teams", "2", "team:team-01", "A")));
        CommandResult fairness = CommandResult.done("fairness of round R1: 2 flags; nothing was changed",
                Map.of("flag-1", "winner-uncertain (team-03): x", "flag-2", "low-agreement (code): y", "basedOnRecords", "38",
                        "report", "{}", "reportHash", "ab"));
        assertEquals("fairness of round R1: 2 flags; nothing was changed\n- winner-uncertain (team-03): x\n- low-agreement (code): y\n"
                + "Based on 38 record entries.", ConsoleModel.fairnessText(fairness));
        CommandResult digest = CommandResult.done("digest of team team-01 in round R1: 1 sentences",
                Map.of("sentence-1", "The queue never loses a message. [s-7]", "comment-s-7", "Never lost a message", "dropped", "1",
                        "label", "Drafted by AI", "digestHash", "cd"));
        assertEquals("digest of team team-01 in round R1: 1 sentences\nDrafted by AI\n\n- The queue never loses a message. [s-7]\n"
                + "    from the comment: \"Never lost a message\"\n\n1 sentences were dropped: they cited no real comment.",
                ConsoleModel.digestText(digest));
        assertEquals("Drafted by AI\n\nThe winner is not certain.",
                ConsoleModel.summaryText(CommandResult.done("summary of round R1", Map.of("summary", "The winner is not certain.", "label", "Drafted by AI"))));
        assertEquals("Refused: no round R9", ConsoleModel.fairnessText(CommandResult.refused("no round R9")));
    }
}
