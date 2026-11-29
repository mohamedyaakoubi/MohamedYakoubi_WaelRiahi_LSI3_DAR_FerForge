package tn.fss.ferforge.judge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tn.fss.ferforge.common.dto.Feedback;
import tn.fss.ferforge.common.dto.Grid;
import tn.fss.ferforge.common.grid.Grids;

/** F3, F18 and design section 10: the form the judge fills in, built from the course grid. */
class EvaluationFormTest {

    private static Grid courseGrid() throws Exception {
        return Grids.parse(Files.readString(Path.of("..", "grids", "peer-review-dar-2026.json")));
    }

    @Test
    void everyMarkStartsAtHalfOnItsStep() throws Exception {
        EvaluationForm form = new EvaluationForm(courseGrid());
        assertEquals(15, form.mark("subject"));  // half of 3 points
        assertEquals(25, form.mark("tech-1"));   // half of 5 points
        assertEquals(5, form.mark("teamwork"));  // half of 1 point
        assertNull(form.missingComment());
    }

    @Test
    void anExtremeMarkAsksForAComment() throws Exception {
        EvaluationForm form = new EvaluationForm(courseGrid());
        form.mark("subject", 30);
        assertTrue(form.commentRequired("subject"));
        assertEquals("subject", form.missingComment());
        form.comment("subject", "A new use of the course technologies.");
        assertNull(form.missingComment());
        form.comment("subject", "   ");
        assertEquals("subject", form.missingComment());
    }

    @Test
    void theWordsCarryCommentsBonusAndBothFinalParts() throws Exception {
        EvaluationForm form = new EvaluationForm(courseGrid());
        form.comment("code", " Clear packages. ");
        form.bonus("advanced-features", " Docker image and SSL. ");
        form.bonus("more-technologies", "RMI, JMS and JNDI.");
        form.bonus("more-technologies", null);
        form.finalComment(" It works. ", " Explain more. ");
        assertEquals(new Feedback(Map.of("code", "Clear packages."), "It works.", "Explain more.",
                Map.of("advanced-features", "Docker image and SSL.")), form.words());
        assertFalse(form.words().bonus().containsKey("more-technologies"));
    }

    @Test
    void theTotalCountsMarksAndBonusUpToItsMaximum() throws Exception {
        EvaluationForm form = new EvaluationForm(courseGrid());
        int marks = form.totalTenths();
        form.bonus("more-technologies", "RMI, JMS and JNDI.");
        form.bonus("advanced-features", "Docker image.");
        form.bonus("corba-other-language", "Python servant.");
        assertEquals(marks + 20, form.totalTenths()); // three boxes, capped at 2 points
    }

    @Test
    void theFormKeepsItsGridAndHandsOutACopyOfItsMarks() throws Exception {
        Grid grid = courseGrid();
        EvaluationForm form = new EvaluationForm(grid);
        assertEquals(grid, form.grid());
        form.mark("subject", 25);
        Map<String, Integer> marks = form.marks();
        assertEquals(25, marks.get("subject"));
        assertEquals(grid.criteria().size(), marks.size());
        form.mark("subject", 10);
        assertEquals(25, marks.get("subject"), "a copy: later changes do not reach it");
    }
}
