package tn.fss.ferforge.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tn.fss.ferforge.common.dto.CommandResult;
import tn.fss.ferforge.common.json.CanonicalJson;

/** F17: the organizer's reviews by reviewer, on screen and as CSV that a spreadsheet opens safely. */
class ReviewsTest {

    private static CommandResult answer() {
        Map<String, String> data = new LinkedHashMap<>();
        Map<String, Object> line = new LinkedHashMap<>(Map.of("reviewer", "team-02-r1", "ownTeam", "team-02", "ownTeamName", "Chat",
                "round", "R1", "team", "team-01", "teamName", "Fer forge", "totalTenths", 215));
        line.put("marks", Map.of("subject", 25, "code", 20));
        line.put("comments", Map.of("subject", "Clear, well argued"));
        line.put("works", "The live ranking");
        line.put("improve", "=HYPERLINK(\"x\")");
        line.put("bonus", Map.of());
        data.put("review:0001", CanonicalJson.write(line));
        return CommandResult.done("1 evaluations in this event", data);
    }

    @Test
    void theScreenGroupsByReviewer() {
        String text = Reviews.text(answer());
        assertTrue(text.contains("team-02-r1 (own team: Chat)"));
        assertTrue(text.contains("R1, Fer forge: 21.5 points"));
        assertTrue(text.contains("subject: Clear, well argued"));
    }

    @Test
    void theCsvQuotesCommasAndNeverStartsAFormula() {
        String[] rows = Reviews.csv(answer()).split("\n");
        assertEquals("reviewer,own_team,round,team,total_points,marks,comments,what_works,what_to_improve,bonus", rows[0]);
        assertTrue(rows[1].startsWith("team-02-r1,Chat,R1,Fer forge,21.5,code=2; subject=2.5,"), rows[1]);
        assertTrue(rows[1].contains("\"subject=Clear, well argued\""), rows[1]);
        assertTrue(rows[1].contains("\"'=HYPERLINK(\"\"x\"\")\""), rows[1]);
    }

    @Test
    void aRefusalIsShownAsSuch() {
        assertEquals("Refused: no event yet", Reviews.text(CommandResult.refused("no event yet")));
    }
}
