package tn.fss.ferforge.common.grid;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import tn.fss.ferforge.common.dto.Criterion;
import tn.fss.ferforge.common.dto.Grid;
import tn.fss.ferforge.common.json.CanonicalJson;

/** F3, F21 and the S2 failure rows: grids are read, checked and kept unchanged through the record. */
class GridsTest {

    static Grid read(String file) throws Exception {
        return Grids.parse(Files.readString(Path.of("..", "grids", file)));
    }

    @Test
    void theCourseGridHasTheTeachersCriteriaAndTotals() throws Exception {
        Grid g = read("peer-review-dar-2026.json");
        assertEquals(Grid.PEER, g.mode());
        assertEquals(10, g.criteria().size());
        assertEquals(270, g.criteriaMaxTenths());
        assertEquals(20, g.bonusMaxTenths());
        assertEquals(300, g.maxTotalTenths());
        assertEquals(3, g.bonusItems().size());
        assertEquals("deadline", g.systemItems().get(0).id());
        assertTrue(g.commentWhenExtreme());
        assertTrue(g.finalCommentRequired());
        assertTrue(g.criterion("subject").orElseThrow().labelFr().startsWith("Choix du sujet"));
    }

    @Test
    void theJuryGridReads() throws Exception {
        Grid g = read("hackathon-jury.json");
        assertEquals(Grid.JURY, g.mode());
        assertEquals(300, g.maxTotalTenths());
        assertTrue(g.bonusItems().isEmpty());
        assertFalse(g.commentWhenExtreme());
        assertFalse(g.finalCommentRequired());
    }

    @Test
    void aGridComesBackUnchangedFromTheRecord() throws Exception {
        for (String file : List.of("peer-review-dar-2026.json", "hackathon-jury.json")) {
            Grid g = read(file);
            assertEquals(g, Grids.fromMap(CanonicalJson.read(CanonicalJson.write(Grids.toMap(g)))));
        }
    }

    private static Map<String, Object> criterion(String id, Object max, Object step) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("id", id);
        c.put("label", "Label");
        c.put("labelFr", "Libellé");
        c.put("maxTenths", max);
        c.put("stepTenths", step);
        return c;
    }

    private static String refusal(Consumer<Map<String, Object>> breakIt) {
        Map<String, Object> grid = new LinkedHashMap<>();
        grid.put("id", "g");
        grid.put("title", "Title");
        grid.put("mode", "jury");
        grid.put("criteria", new ArrayList<>(List.of(criterion("a", 30, 5))));
        breakIt.accept(grid);
        return assertThrows(IllegalArgumentException.class, () -> Grids.fromMap(grid)).getMessage();
    }

    @SuppressWarnings("unchecked")
    @Test
    void brokenGridsAreRefusedWithTheExactProblem() {
        assertEquals("grid: the id a is used twice",
                refusal(g -> ((List<Object>) g.get("criteria")).add(criterion("a", 10, 5))));
        assertEquals("grid: the step of b does not divide its maximum",
                refusal(g -> ((List<Object>) g.get("criteria")).add(criterion("b", 10, 3))));
        assertEquals("grid: mode must be \"peer\" or \"jury\"", refusal(g -> g.put("mode", "party")));
        assertEquals("grid: a grid needs at least one criterion", refusal(g -> g.put("criteria", List.of())));
        assertEquals("grid: criterion id must be 1 to 32 lowercase letters, digits or -",
                refusal(g -> g.put("criteria", List.of(criterion("Not An Id", 10, 5)))));
        assertEquals("grid: maximum of a must be a whole number of tenths from 1 to 1000",
                refusal(g -> g.put("criteria", List.of(criterion("a", 0, 5)))));
        assertEquals("grid: criteria must be a list of objects", refusal(g -> g.put("criteria", "a")));
    }

    @Test
    void aCommentIsRequiredAtZeroAtTheFullMarkAndBelowHalf() throws Exception {
        Grid peer = read("peer-review-dar-2026.json");
        Criterion subject = peer.criterion("subject").orElseThrow(); // maximum 3 points = 30 tenths
        assertTrue(peer.commentRequired(subject, 0));
        assertTrue(peer.commentRequired(subject, 10));
        assertFalse(peer.commentRequired(subject, 15)); // exactly half
        assertFalse(peer.commentRequired(subject, 25));
        assertTrue(peer.commentRequired(subject, 30));
        Grid jury = read("hackathon-jury.json");
        assertFalse(jury.commentRequired(jury.criteria().get(0), 0));
    }

    @Test
    void bonusPointsAreCappedAtTheBonusMaximum() throws Exception {
        Grid peer = read("peer-review-dar-2026.json");
        assertEquals(0, peer.bonusTenths(0));
        assertEquals(10, peer.bonusTenths(1));
        assertEquals(20, peer.bonusTenths(2));
        assertEquals(20, peer.bonusTenths(3));
    }

    // ------------------------------------------------------------------ cases mutation testing found untested

    private static Grid accepted(Consumer<Map<String, Object>> change) {
        Map<String, Object> grid = new LinkedHashMap<>();
        grid.put("id", "g");
        grid.put("title", "Title");
        grid.put("mode", "jury");
        grid.put("criteria", new ArrayList<>(List.of(criterion("a", 30, 5))));
        change.accept(grid);
        return Grids.fromMap(grid);
    }

    @Test
    void labelAndPointLimitsAreExact() {
        assertEquals(Grids.MAX_LABEL, accepted(g -> g.put("title", "t".repeat(Grids.MAX_LABEL))).title().length());
        assertEquals("grid: grid title must be a text of 1 to 300 characters",
                refusal(g -> g.put("title", "t".repeat(Grids.MAX_LABEL + 1))));
        assertEquals(Grids.MAX_POINTS_TENTHS,
                accepted(g -> g.put("criteria", List.of(criterion("a", Grids.MAX_POINTS_TENTHS, 5)))).criteriaMaxTenths());
        assertEquals("grid: maximum of a must be a whole number of tenths from 1 to 1000",
                refusal(g -> g.put("criteria", List.of(criterion("a", Grids.MAX_POINTS_TENTHS + 1, 1)))));
    }

    @Test
    void everyItemOfAListMustBeAnObject() {
        assertEquals("grid: criteria must be a list of objects",
                refusal(g -> g.put("criteria", List.of(criterion("a", 10, 5), "b"))));
    }

    @Test
    void lookupsFindOnlyWhatTheGridHas() throws Exception {
        Grid peer = read("peer-review-dar-2026.json");
        assertEquals("tech-1", peer.criterion("tech-1").orElseThrow().id());
        assertTrue(peer.criterion("nothing").isEmpty());
        assertTrue(peer.hasBonusItem("more-technologies"));
        assertFalse(peer.hasBonusItem("nothing"));
    }
}
