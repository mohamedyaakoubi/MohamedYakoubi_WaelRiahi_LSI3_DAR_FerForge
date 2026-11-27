package tn.fss.ferforge.common.dto;

import java.io.Serializable;
import java.util.List;
import java.util.Optional;

/**
 * A grading grid (design F3): the criteria a judge marks, optional bonus boxes, and points the
 * system fills in. In peer mode the comment rules of design section 10 apply; {@code Grids} reads
 * a grid from JSON and checks it.
 */
public record Grid(String id, String title, String mode, List<Criterion> criteria, List<BonusItem> bonusItems,
                   int bonusMaxTenths, int bonusTenthsPerItem, List<SystemItem> systemItems,
                   boolean commentWhenExtreme, boolean finalCommentRequired) implements Serializable {

    public static final String PEER = "peer";
    public static final String JURY = "jury";

    public Grid {
        criteria = List.copyOf(criteria);
        bonusItems = List.copyOf(bonusItems);
        systemItems = List.copyOf(systemItems);
    }

    public int criteriaMaxTenths() {
        return criteria.stream().mapToInt(Criterion::maxTenths).sum();
    }

    /** The highest possible total: every criterion at its maximum, the full bonus and every system point. */
    public int maxTotalTenths() {
        return criteriaMaxTenths() + bonusMaxTenths + systemItems.stream().mapToInt(SystemItem::maxTenths).sum();
    }

    public Optional<Criterion> criterion(String criterionId) {
        return criteria.stream().filter(c -> c.id().equals(criterionId)).findFirst();
    }

    public boolean hasBonusItem(String itemId) {
        return bonusItems.stream().anyMatch(b -> b.id().equals(itemId));
    }

    /** Design section 10: a comment is required for a mark of 0, the full mark, or below half of the maximum. */
    public boolean commentRequired(Criterion criterion, int markTenths) {
        return commentWhenExtreme
                && (markTenths == 0 || markTenths == criterion.maxTenths() || markTenths * 2 < criterion.maxTenths());
    }

    /** What ticked bonus boxes are worth: so much per box, never more than the bonus maximum. */
    public int bonusTenths(int tickedBoxes) {
        return Math.min(bonusMaxTenths, tickedBoxes * bonusTenthsPerItem);
    }
}
