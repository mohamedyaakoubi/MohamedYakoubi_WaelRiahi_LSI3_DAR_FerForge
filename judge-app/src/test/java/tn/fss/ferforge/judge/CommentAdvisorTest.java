package tn.fss.ferforge.judge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.rmi.ConnectException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tn.fss.ferforge.common.crypto.ClientIdentity;
import tn.fss.ferforge.common.dto.CheckAnswer;
import tn.fss.ferforge.common.dto.CheckRequest;
import tn.fss.ferforge.common.score.CheckPayload;

/** F14 a on the judge's side: the same signed request until the answer is there, and never a blocked judge. */
class CommentAdvisorTest {

    private final ClientIdentity identity = ClientIdentity.inMemory();
    private final Deque<CheckAnswer> answers = new ArrayDeque<>();
    private final List<CheckRequest> sent = new ArrayList<>();
    private final List<Long> pauses = new ArrayList<>();
    private final CommentAdvisor advisor = new CommentAdvisor(() -> (space, request) -> {
        sent.add(request);
        return answers.isEmpty() ? CheckAnswer.working() : answers.pop();
    }, identity, pauses::add);

    @BeforeEach
    void enroll() throws Exception {
        identity.rememberId("rev-1");
    }

    private String advise() {
        return advisor.advise("n1", "idea", 5, "A brilliant idea.");
    }

    @Test
    void theSameSignedRequestIsSentUntilTheAnswerIsThere() {
        answers.addAll(List.of(CheckAnswer.working(), CheckAnswer.working(), CheckAnswer.ready(false, "Praise with a low mark.")));
        assertEquals("AI: the comment may not fit the mark. Praise with a low mark.", advise());
        assertEquals(3, sent.size());
        assertEquals(1, new HashSet<>(sent).size(), "a repeat must be the same request, or it would be paid again");
        assertTrue(CheckPayload.verify(sent.get(0), identity.publicKeyBase64()));
        assertEquals(List.of(CommentAdvisor.PAUSE_MILLIS, CommentAdvisor.PAUSE_MILLIS), pauses);
    }

    @Test
    void aFittingCommentARefusalAndAnAbsentHelperAreEachSaidPlainly() {
        answers.add(CheckAnswer.ready(true, "Both are low."));
        assertEquals("AI: the comment fits the mark. Both are low.", advise());
        answers.add(CheckAnswer.refused("no such round is open"));
        assertEquals("Not checked: no such round is open", advise());
        answers.add(CheckAnswer.off("the AI helper is off for now"));
        assertEquals("No AI advice: the AI helper is off for now. You can send as usual.", advise());
    }

    @Test
    void anAnswerThatNeverComesEndsTheWait() {
        assertEquals("No AI advice: no answer in time. You can send as usual.", advise());
        assertEquals(CommentAdvisor.MOST_ASKS, sent.size());
    }

    @Test
    void aServerThatDoesNotAnswerNeverBlocksTheJudge() {
        CommentAdvisor gone = new CommentAdvisor(() -> {
            throw new ConnectException("refused");
        }, identity, pauses::add);
        assertEquals("No AI advice: the server does not answer. You can send as usual.", gone.advise("n1", "idea", 5, "x"));
        CommentAdvisor older = new CommentAdvisor(() -> {
            throw new javax.naming.NameNotFoundException("FerForge.AiService");
        }, identity, pauses::add);
        assertEquals("No AI advice: the server does not answer. You can send as usual.", older.advise("n1", "idea", 5, "x"));
    }

    @Test
    void beforeEnrollingNothingIsSent() {
        CommentAdvisor fresh = new CommentAdvisor(() -> {
            throw new AssertionError("looked up");
        }, ClientIdentity.inMemory(), pauses::add);
        assertEquals("Enroll first", fresh.advise("n1", "idea", 5, "x"));
    }
}
