package tn.fss.ferforge.server.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.RejectedExecutionException;
import org.junit.jupiter.api.Test;
import tn.fss.ferforge.common.dto.CommandResult;
import tn.fss.ferforge.common.json.CanonicalJson;

/** Design F14 c and F13, threat model T71 to T73: what the model gets and what the organizer sees. */
class SummaryServiceTest {

    private static final String REPORT = CanonicalJson.write(Map.of(
            "roundId", "R1", "missingCount", 2,
            "teams", List.of(
                    Map.of("teamId", "t1", "evaluations", 3, "rawKnown", true, "rawMean", 245.0, "rawRank", 1,
                            "adjustedKnown", true, "adjusted", 230.0, "adjustedRank", 2, "rankLow", 1, "rankHigh", 2),
                    Map.of("teamId", "t2", "evaluations", 1, "rawKnown", true, "rawMean", 200.0, "rawRank", 2,
                            "adjustedKnown", false, "adjusted", 0.0, "adjustedRank", 0, "rankLow", 1, "rankHigh", 2)),
            "criteria", List.of(Map.of("criterionId", "idea", "alphaKnown", true, "alpha", 0.71),
                    Map.of("criterionId", "code", "alphaKnown", false, "alpha", 0.0)),
            "judges", List.of(Map.of("judgeId", "rev-1", "leniency", 3.5))));

    private final List<Runnable> waiting = new ArrayList<>();
    private final List<Map<String, String>> asked = new ArrayList<>();

    private SummaryService service(Optional<String> report, AiHelpers.Summary answer) {
        return new SummaryService(round -> report, (id, figures) -> {
            asked.add(figures);
            return answer;
        }, waiting::add);
    }

    @Test
    void theFiguresAreTheReportsInPointsAndNeverNameAJudge() {
        Map<String, String> f = SummaryService.figures(CanonicalJson.read(REPORT));
        Map<String, String> expected = new LinkedHashMap<>();
        expected.put("team t1 evaluations", "3");
        expected.put("team t1 raw average (points)", "24.5");
        expected.put("team t1 raw rank", "1");
        expected.put("team t1 adjusted average (points)", "23");
        expected.put("team t1 adjusted rank", "2");
        expected.put("team t1 best likely rank", "1");
        expected.put("team t1 worst likely rank", "2");
        expected.put("team t2 evaluations", "1");
        expected.put("team t2 raw average (points)", "20");
        expected.put("team t2 raw rank", "2");
        expected.put("team t2 best likely rank", "1");
        expected.put("team t2 worst likely rank", "2");
        expected.put("evaluations in the round", "4");
        expected.put("agreement of judges on idea (alpha, 1 is full agreement)", "0.71");
        expected.put("missing evaluations", "2");
        assertEquals(expected, f);
        assertFalse(f.toString().contains("rev-1"), "a judge's id never goes to the model (T72)");
    }

    @Test
    void theCommandAnswersWorkingAndTheSameCommandLaterGetsTheLabelledSummary() {
        SummaryService summaries = service(Optional.of(REPORT),
                new AiHelpers.Summary(true, "Team t1 leads with 24.5 points.", "", "AI draft, to be checked by a person"));
        assertEquals(SummaryService.working("R1"), summaries.summarize("R1"));
        assertEquals(SummaryService.working("R1"), summaries.summarize("R1"));
        assertEquals(1, waiting.size(), "a repeat starts no second paid call");
        waiting.remove(0).run();
        CommandResult done = summaries.summarize("R1");
        assertTrue(done.ok(), done.message());
        assertEquals(Map.of("summary", "Team t1 leads with 24.5 points.", "label", "AI draft, to be checked by a person"), done.data());
        assertEquals(1, asked.size());
    }

    @Test
    void aSummaryWithAnInventedNumberIsRefusedAndSaysWhy() {
        SummaryService summaries = service(Optional.of(REPORT),
                new AiHelpers.Summary(false, "", "the summary has numbers the code did not compute: 99", "AI draft, to be checked by a person"));
        summaries.summarize("R1");
        waiting.remove(0).run();
        assertEquals("the AI summary was refused: the summary has numbers the code did not compute: 99", summaries.summarize("R1").message());
    }

    @Test
    void withoutAnAnalysisOrAModelOrWithACapNothingIsSummarized() {
        assertEquals("run the fairness analysis of round R1 first", service(Optional.empty(), null).summarize("R1").message());
        assertEquals("the AI helper is not set up on this server", SummaryService.off().summarize("R1").message());
        SummaryService capped = new SummaryService(round -> Optional.of(REPORT), (id, figures) -> {
            throw new BudgetExceeded("cap");
        }, waiting::add);
        capped.summarize("R1");
        waiting.remove(0).run();
        assertEquals("the AI helper is off for now (a spending cap is reached)", capped.summarize("R1").message());
        SummaryService busy = new SummaryService(round -> Optional.of(REPORT), (id, figures) -> null, task -> {
            throw new RejectedExecutionException();
        });
        assertEquals("another summary is being written; try again when it is done", busy.summarize("R1").message());
        assertEquals("another summary is being written; try again when it is done", busy.summarize("R1").message());
    }
}
