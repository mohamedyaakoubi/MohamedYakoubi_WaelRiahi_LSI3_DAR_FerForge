package tn.fss.ferforge.common.dto;

import java.io.Serializable;
import java.util.Map;

/**
 * The words of an evaluation: a comment per criterion (by criterion id), the two parts of the
 * final comment, and a one-line justification per ticked bonus box (by box id). The record keeps
 * only their fingerprint, which the judge signs; the texts are stored apart (threat model T26).
 */
public record Feedback(Map<String, String> comments, String works, String improve, Map<String, String> bonus)
        implements Serializable {

    public Feedback {
        comments = comments == null ? null : Map.copyOf(comments);
        bonus = bonus == null ? null : Map.copyOf(bonus);
    }

    /** No words at all, for a jury grid that asks for none. */
    public static Feedback none() {
        return new Feedback(Map.of(), "", "", Map.of());
    }
}
