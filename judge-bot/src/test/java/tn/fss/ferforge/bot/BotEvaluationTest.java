package tn.fss.ferforge.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;
import org.junit.jupiter.api.Test;
import tn.fss.ferforge.common.dto.Criterion;
import tn.fss.ferforge.common.dto.Grid;
import tn.fss.ferforge.common.grid.Grids;

/** F20: a bot's evaluation is valid for the grid it is given, whatever the random choices. */
class BotEvaluationTest {

    private static Grid grid(String file) throws Exception {
        return Grids.parse(Files.readString(Path.of("..", "grids", file)));
    }

    @Test
    void everyMarkIsOnItsStepWithinRangeAndCommentedWhenTheGridSaysSo() throws Exception {
        for (String file : new String[] {"peer-review-dar-2026.json", "hackathon-jury.json"}) {
            Grid g = grid(file);
            Random random = new Random(42); // fixed seed: a failure can be replayed
            for (int i = 0; i < 200; i++) {
                BotEvaluation.Evaluation e = BotEvaluation.make(g, random);
                assertEquals(g.criteria().size(), e.marks().size());
                for (Criterion c : g.criteria()) {
                    int mark = e.marks().get(c.id());
                    assertTrue(mark >= 0 && mark <= c.maxTenths() && mark % c.stepTenths() == 0, file + " " + c.id() + " " + mark);
                    assertEquals(g.commentRequired(c, mark), e.words().comments().containsKey(c.id()), file + " " + c.id());
                }
            }
        }
    }

    @Test
    void aPeerGridGetsBothPartsOfTheFinalCommentAndAJuryGridNone() throws Exception {
        var peer = BotEvaluation.make(grid("peer-review-dar-2026.json"), new Random(1));
        assertEquals(BotEvaluation.WORKS, peer.words().works());
        assertEquals(BotEvaluation.IMPROVE, peer.words().improve());
        var jury = BotEvaluation.make(grid("hackathon-jury.json"), new Random(1));
        assertEquals("", jury.words().works());
    }
}
