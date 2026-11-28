package tn.fss.ferforge.server.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import tn.fss.ferforge.common.dto.Feedback;
import tn.fss.ferforge.common.dto.Grid;
import tn.fss.ferforge.common.dto.SignedScore;
import tn.fss.ferforge.common.grid.Grids;

/** F3, F21, design section 10 and threat model T28: the server's own checks of an evaluation. */
class EvaluationRulesTest {

    private static final Grid PEER = Grids.fromMap(EngineFixture.peerGrid());
    private static final Grid JURY = Grids.fromMap(EngineFixture.juryGrid());
    private static final String WORKS = "The live ranking works on every screen we tried.";
    private static final String IMPROVE = "The README should explain how to start the server.";

    private static SignedScore evaluation(Map<String, Integer> marks, Feedback words) {
        return new SignedScore("s-1", "R1", "team-a", "judge-1", marks, words, "n", new byte[64]);
    }

    private static Optional<String> check(Map<String, Integer> marks, Map<String, String> comments) {
        return EvaluationRules.check(PEER, evaluation(marks, new Feedback(comments, WORKS, IMPROVE, Map.of())));
    }

    @Test
    void aCompleteEvaluationPasses() {
        assertEquals(Optional.empty(), check(EngineFixture.middleMarks(), Map.of()));
    }

    @Test
    void everyCriterionNeedsOneMarkOnItsStepWithinItsMaximum() {
        assertEquals(Optional.of("no mark for code"), check(Map.of("idea", 20), Map.of()));
        assertEquals(Optional.of("unknown criterion x"), check(Map.of("idea", 20, "code", 15, "x", 5), Map.of()));
        assertEquals(Optional.of("mark out of range for idea"), check(Map.of("idea", 35, "code", 15), Map.of()));
        assertEquals(Optional.of("mark out of range for idea"), check(Map.of("idea", -5, "code", 15), Map.of()));
        assertEquals(Optional.of("the mark for idea is not on its step"), check(Map.of("idea", 22, "code", 15), Map.of()));
    }

    @Test
    void zeroFullOrBelowHalfNeedsAComment() {
        String required = "a comment is required for idea (a mark of 0, the full mark, or below half)";
        assertEquals(Optional.of(required), check(Map.of("idea", 0, "code", 15), Map.of()));
        assertEquals(Optional.of(required), check(Map.of("idea", 30, "code", 15), Map.of()));
        assertEquals(Optional.of(required), check(Map.of("idea", 10, "code", 15), Map.of()));
        assertEquals(Optional.of(required), check(Map.of("idea", 0, "code", 15), Map.of("idea", "ok")));
        assertEquals(Optional.empty(), check(Map.of("idea", 15, "code", 15), Map.of())); // exactly half
        assertEquals(Optional.empty(), check(Map.of("idea", 0, "code", 15), Map.of("idea", "No idea was shown at all.")));
    }

    @Test
    void theFinalCommentNeedsTwoFullSentences() {
        var marks = EngineFixture.middleMarks();
        assertEquals(Optional.of("the final comment needs a full sentence under \"What works\""),
                EvaluationRules.check(PEER, evaluation(marks, new Feedback(Map.of(), "", IMPROVE, Map.of()))));
        assertEquals(Optional.of("the final comment needs a full sentence under \"What to improve\""),
                EvaluationRules.check(PEER, evaluation(marks, new Feedback(Map.of(), WORKS, "Fine, fine, fine.", Map.of()))));
    }

    @Test
    void aJuryGridAsksForNoWords() {
        assertEquals(Optional.empty(), EvaluationRules.check(JURY, evaluation(Map.of("innovation", 0, "pitch", 100), Feedback.none())));
    }

    @Test
    void eachTickedBonusBoxNeedsAOneLineJustification() {
        var marks = EngineFixture.middleMarks();
        String justify = "justify the bonus box extra in one line of 10 to 200 characters";
        for (String why : new String[] {"yes", "two\nlines here", "x".repeat(201)}) {
            assertEquals(Optional.of(justify),
                    EvaluationRules.check(PEER, evaluation(marks, new Feedback(Map.of(), WORKS, IMPROVE, Map.of("extra", why)))));
        }
        assertEquals(Optional.of("unknown bonus box other"),
                EvaluationRules.check(PEER, evaluation(marks, new Feedback(Map.of(), WORKS, IMPROVE, Map.of("other", "A good reason.")))));
        assertEquals(Optional.empty(),
                EvaluationRules.check(PEER, evaluation(marks, new Feedback(Map.of(), WORKS, IMPROVE, Map.of("extra", "Docker image ready.")))));
    }

    @Test
    void textsHaveLengthLimitsAndNoControlCharacters() {
        var marks = EngineFixture.middleMarks();
        String tooLong = "the comment for idea is too long or has control characters";
        assertEquals(Optional.of(tooLong), check(marks, Map.of("idea", "a ".repeat(501))));
        assertEquals(Optional.of(tooLong), check(marks, Map.of("idea", "a bell \u0007 here")));
        assertEquals(Optional.of("the final comment is too long or has control characters"),
                EvaluationRules.check(PEER, evaluation(marks, new Feedback(Map.of(), "w ".repeat(1001), IMPROVE, Map.of()))));
        assertEquals(Optional.empty(), EvaluationRules.check(PEER, evaluation(marks,
                new Feedback(Map.of(), WORKS + "\nSecond line, still fine.", IMPROVE, Map.of()))));
    }
}
