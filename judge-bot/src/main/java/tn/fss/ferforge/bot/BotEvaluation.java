package tn.fss.ferforge.bot;

import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import tn.fss.ferforge.common.dto.Criterion;
import tn.fss.ferforge.common.dto.Feedback;
import tn.fss.ferforge.common.dto.Grid;

/**
 * A valid evaluation for any grid, as a judge bot sends it (design F20): a mark on each criterion's
 * step, between half and just under the maximum when the grid allows it, so no comment is needed;
 * when the only marks possible need a comment (for example a 1-point criterion with half-point
 * steps), the bot writes one. With a peer grid it fills both parts of the final comment.
 */
public final class BotEvaluation {

    static final String COMMENT = "The bot gives this mark during a load test.";
    static final String WORKS = "The ranking updated on every screen during the test.";
    static final String IMPROVE = "Nothing to suggest: this evaluation comes from a load test.";

    public record Evaluation(Map<String, Integer> marks, Feedback words) {}

    private BotEvaluation() {}

    public static Evaluation make(Grid grid, Random random) {
        Map<String, Integer> marks = new HashMap<>();
        Map<String, String> comments = new HashMap<>();
        for (Criterion c : grid.criteria()) {
            int step = c.stepTenths();
            int low = ((c.maxTenths() + 1) / 2 + step - 1) / step * step; // the first mark on the step at or above half
            int high = c.maxTenths() - step;
            int mark = low <= high ? low + random.nextInt((high - low) / step + 1) * step : c.maxTenths();
            marks.put(c.id(), mark);
            if (grid.commentRequired(c, mark)) {
                comments.put(c.id(), COMMENT);
            }
        }
        boolean words = grid.finalCommentRequired();
        return new Evaluation(marks, new Feedback(comments, words ? WORKS : "", words ? IMPROVE : "", Map.of()));
    }
}
