package tn.fss.ferforge.judge;

import java.util.LinkedHashMap;
import java.util.Map;
import tn.fss.ferforge.common.dto.Criterion;
import tn.fss.ferforge.common.dto.Feedback;
import tn.fss.ferforge.common.dto.Grid;

/**
 * What the judge's form holds, apart from the window: marks in tenths, comments, bonus
 * justifications and the final comment, and which comments the grid requires right now (design
 * section 10). The server checks everything again (ASVS v5.0.0-2.2.2); this only helps the judge.
 */
public final class EvaluationForm {

    private final Grid grid;
    private final Map<String, Integer> marks = new LinkedHashMap<>();
    private final Map<String, String> comments = new LinkedHashMap<>();
    private final Map<String, String> bonus = new LinkedHashMap<>();
    private String works = "";
    private String improve = "";

    public EvaluationForm(Grid grid) {
        this.grid = grid;
        for (Criterion c : grid.criteria()) {
            marks.put(c.id(), (c.maxTenths() / 2 / c.stepTenths()) * c.stepTenths()); // start at half, on the step
        }
    }

    public Grid grid() {
        return grid;
    }

    public void mark(String criterionId, int tenths) {
        marks.put(criterionId, tenths);
    }

    public int mark(String criterionId) {
        return marks.get(criterionId);
    }

    public void comment(String criterionId, String text) {
        if (text == null || text.isBlank()) {
            comments.remove(criterionId);
        } else {
            comments.put(criterionId, text.strip());
        }
    }

    /** Ticks a bonus box with its justification, or unticks it when the justification is null. */
    public void bonus(String itemId, String justification) {
        if (justification == null) {
            bonus.remove(itemId);
        } else {
            bonus.put(itemId, justification.strip());
        }
    }

    public void finalComment(String works, String improve) {
        this.works = works == null ? "" : works.strip();
        this.improve = improve == null ? "" : improve.strip();
    }

    public boolean commentRequired(String criterionId) {
        Criterion c = grid.criterion(criterionId).orElseThrow();
        return grid.commentRequired(c, marks.get(criterionId));
    }

    /** The first criterion whose required comment is still missing, or null. */
    public String missingComment() {
        for (Criterion c : grid.criteria()) {
            if (commentRequired(c.id()) && !comments.containsKey(c.id())) {
                return c.id();
            }
        }
        return null;
    }

    public int totalTenths() {
        return marks.values().stream().mapToInt(Integer::intValue).sum() + grid.bonusTenths(bonus.size());
    }

    public Map<String, Integer> marks() {
        return Map.copyOf(marks);
    }

    public Feedback words() {
        return new Feedback(comments, works, improve, bonus);
    }
}
