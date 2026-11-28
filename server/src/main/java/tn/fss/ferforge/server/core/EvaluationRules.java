package tn.fss.ferforge.server.core;

import java.util.Map;
import java.util.Optional;
import tn.fss.ferforge.common.dto.Criterion;
import tn.fss.ferforge.common.dto.Feedback;
import tn.fss.ferforge.common.dto.Grid;
import tn.fss.ferforge.common.dto.SignedScore;

/**
 * Checks an evaluation against its grid on the server, whatever the app checked before (design
 * F3, section 10; ASVS v5.0.0-2.2.1, 2.2.2, 2.2.3; threat model T28). The limits and rules:
 *
 * <ul>
 *   <li>a mark for every criterion and no other; each mark between 0 and the maximum, on the step;</li>
 *   <li>in a grid with comment rules, a comment for a mark of 0, the full mark or below half the
 *       maximum, of at least 3 words and 10 characters;</li>
 *   <li>in a grid with a final comment, "What works" and "What to improve" each of at least
 *       4 words and 20 characters (our measurable reading of "one full sentence");</li>
 *   <li>each ticked bonus box justified in one line of 10 to 200 characters;</li>
 *   <li>a comment at most 1,000 characters, each final part at most 2,000; no control
 *       characters but tab and line breaks in comments and final parts, none in justifications.</li>
 * </ul>
 */
final class EvaluationRules {

    static final int MAX_COMMENT = 1_000;
    static final int MAX_FINAL_PART = 2_000;
    static final int MAX_JUSTIFICATION = 200;

    private EvaluationRules() {}

    static Optional<String> check(Grid grid, SignedScore score) {
        Map<String, Integer> marks = score.marks();
        for (Criterion c : grid.criteria()) {
            Integer mark = marks.get(c.id());
            if (mark == null) {
                return Optional.of("no mark for " + c.id());
            }
            if (mark < 0 || mark > c.maxTenths()) {
                return Optional.of("mark out of range for " + c.id());
            }
            if (mark % c.stepTenths() != 0) {
                return Optional.of("the mark for " + c.id() + " is not on its step");
            }
        }
        for (String id : marks.keySet()) {
            if (grid.criterion(id).isEmpty()) {
                return Optional.of("unknown criterion " + id);
            }
        }
        Feedback words = score.feedback();
        for (Map.Entry<String, String> comment : words.comments().entrySet()) {
            if (grid.criterion(comment.getKey()).isEmpty()) {
                return Optional.of("comment for an unknown criterion");
            }
            if (comment.getValue().length() > MAX_COMMENT || hasControlCharacters(comment.getValue(), true)) {
                return Optional.of("the comment for " + comment.getKey() + " is too long or has control characters");
            }
        }
        for (Criterion c : grid.criteria()) {
            if (grid.commentRequired(c, marks.get(c.id())) && !isSentence(words.comments().getOrDefault(c.id(), ""), 3, 10)) {
                return Optional.of("a comment is required for " + c.id() + " (a mark of 0, the full mark, or below half)");
            }
        }
        for (String part : new String[] {words.works(), words.improve()}) {
            if (part.length() > MAX_FINAL_PART || hasControlCharacters(part, true)) {
                return Optional.of("the final comment is too long or has control characters");
            }
        }
        if (grid.finalCommentRequired()) {
            if (!isSentence(words.works(), 4, 20)) {
                return Optional.of("the final comment needs a full sentence under \"What works\"");
            }
            if (!isSentence(words.improve(), 4, 20)) {
                return Optional.of("the final comment needs a full sentence under \"What to improve\"");
            }
        }
        for (Map.Entry<String, String> box : words.bonus().entrySet()) {
            if (!grid.hasBonusItem(box.getKey())) {
                return Optional.of("unknown bonus box " + box.getKey());
            }
            String why = box.getValue();
            if (why.strip().length() < 10 || why.length() > MAX_JUSTIFICATION || hasControlCharacters(why, false)) {
                return Optional.of("justify the bonus box " + box.getKey() + " in one line of 10 to 200 characters");
            }
        }
        return Optional.empty();
    }

    /** At least so many words that contain a letter, and so many characters once trimmed. */
    static boolean isSentence(String text, int minWords, int minChars) {
        String trimmed = text.strip();
        if (trimmed.length() < minChars) {
            return false;
        }
        long words = 0;
        for (String token : trimmed.split("\\s+")) {
            if (token.codePoints().anyMatch(Character::isLetter)) {
                words++;
            }
        }
        return words >= minWords;
    }

    static boolean hasControlCharacters(String text, boolean lineBreaksAllowed) {
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            boolean allowed = lineBreaksAllowed && (ch == '\n' || ch == '\r' || ch == '\t');
            if (Character.isISOControl(ch) && !allowed) {
                return true;
            }
        }
        return false;
    }
}
