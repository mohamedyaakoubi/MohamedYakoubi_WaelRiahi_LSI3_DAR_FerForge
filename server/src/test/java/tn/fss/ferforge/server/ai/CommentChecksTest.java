package tn.fss.ferforge.server.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.security.KeyPair;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tn.fss.ferforge.common.crypto.Ed25519Keys;
import tn.fss.ferforge.common.dto.CheckAnswer;
import tn.fss.ferforge.common.dto.CheckRequest;
import tn.fss.ferforge.common.dto.Criterion;
import tn.fss.ferforge.common.dto.Grid;
import tn.fss.ferforge.common.dto.RoundView;
import tn.fss.ferforge.common.score.CheckPayload;
import tn.fss.ferforge.server.core.CallLimit;
import tn.fss.ferforge.server.core.Clock;

/** F14 a and threat model T70 to T72: who may ask for a check, what it costs, and how the answer comes back. */
class CommentChecksTest {

    @TempDir
    Path dir;

    private final KeyPair rev1 = Ed25519Keys.generate();
    private final KeyPair rev2 = Ed25519Keys.generate();
    private final Map<String, String> keys = Map.of("rev-1", Ed25519Keys.encodePublic(rev1.getPublic()),
            "rev-2", Ed25519Keys.encodePublic(rev2.getPublic()));
    private final Deque<Runnable> waiting = new ArrayDeque<>();
    private final List<ModelClient.Prompt> asked = new ArrayList<>();
    private boolean open = true;
    private AiHelpers helpers;
    private CommentChecks checks;

    @BeforeEach
    void setUp() throws Exception {
        ModelClient model = prompt -> {
            asked.add(prompt);
            return new ModelClient.Reply("{\"consistent\": false, \"reason\": \"Praise with a low mark.\"}", 100, 50);
        };
        helpers = new AiHelpers(new MeteredModel(model, Ledger.open(dir.resolve("ai.jsonl")), new Caps(1, 1, 1, 1),
                () -> Instant.parse("2026-12-06T10:00:00Z")));
        checks = new CommentChecks(this::round, id -> Optional.ofNullable(keys.get(id)), helpers, waiting::add);
    }

    private RoundView round() {
        Grid grid = new Grid("g", "Grid", Grid.JURY, List.of(new Criterion("idea", "Idea", "Idée", 30, 5)), List.of(), 0, 0, List.of(),
                false, false);
        return new RoundView("R1", List.of(), open, 60_000, "n1", "server-key", grid);
    }

    private CheckRequest request(String id, String comment) {
        return CheckPayload.sign(rev1.getPrivate(), "rev-1", id, "idea", 5, comment, "n1");
    }

    private void work() {
        while (!waiting.isEmpty()) {
            waiting.pop().run();
        }
    }

    @Test
    void theFirstAskStartsTheWorkAndTheSameAskLaterGetsTheAnswer() {
        CheckRequest r = request("a", "A brilliant idea.");
        assertEquals(CheckAnswer.working(), checks.check(r));
        assertEquals(CheckAnswer.working(), checks.check(r), "still at work, not started twice");
        work();
        assertEquals(CheckAnswer.ready(false, "Praise with a low mark."), checks.check(r));
        assertEquals(1, asked.size(), "one press, one paid call");
        assertTrue(asked.get(0).text().contains("Mark: 0.5 out of 3"), asked.get(0).text());
    }

    @Test
    void theSameRequestIdWithAnotherCommentIsAnotherRequest() {
        checks.check(request("a", "A brilliant idea."));
        work();
        assertEquals(CheckAnswer.working(), checks.check(request("a", "A weak idea.")));
        work();
        assertEquals(2, asked.size());
    }

    @Test
    void aJudgeWhoAsksTooOftenIsAskedToWaitAndForgedAsksUseNoAllowance() {
        AtomicLong now = new AtomicLong();
        Clock clock = new Clock() {
            @Override
            public long monotonicNanos() {
                return now.get();
            }

            @Override
            public long wallMillis() {
                return 0;
            }
        };
        CommentChecks limited = new CommentChecks(this::round, id -> Optional.ofNullable(keys.get(id)), helpers, waiting::add,
                new CallLimit(3, 500_000_000L, clock));
        CheckRequest forged = CheckPayload.sign(rev2.getPrivate(), "rev-1", "f", "idea", 5, "A brilliant idea.", "n1");
        for (int i = 0; i < 10; i++) {
            assertEquals(CheckAnswer.refused("unknown judge or bad signature"), limited.check(forged));
        }
        CheckRequest r = request("a", "A brilliant idea.");
        for (int i = 0; i < 3; i++) {
            assertEquals(CheckAnswer.working(), limited.check(r));
        }
        assertEquals(CheckAnswer.refused(CommentChecks.TOO_OFTEN), limited.check(r));
        now.addAndGet(500_000_000L);
        assertEquals(CheckAnswer.working(), limited.check(r), "one more ask after half a second");
        work();
        assertEquals(1, asked.size(), "the refused asks cost nothing");
    }

    @Test
    void eachJudgeHasOneCheckAtWorkAndDoesNotHoldUpTheOthers() {
        checks.check(request("a", "One."));
        assertEquals(CheckAnswer.refused("your earlier check is still at work"), checks.check(request("b", "Two.")));
        CheckRequest other = CheckPayload.sign(rev2.getPrivate(), "rev-2", "a", "idea", 5, "One.", "n1");
        assertEquals(CheckAnswer.working(), checks.check(other));
        work();
        assertEquals(CheckAnswer.working(), checks.check(request("b", "Two.")), "free again once the first is answered");
    }

    @Test
    void nothingIsAskedOfTheModelForARequestThatWouldNotBeAValidEvaluation() {
        CheckRequest good = request("a", "Fine.");
        List<CheckRequest> bad = new ArrayList<>(List.of(
                CheckPayload.sign(rev2.getPrivate(), "rev-1", "a", "idea", 5, "Fine.", "n1"), // another judge's key
                CheckPayload.sign(rev1.getPrivate(), "rev-9", "a", "idea", 5, "Fine.", "n1"), // never enrolled
                CheckPayload.sign(rev1.getPrivate(), "rev-1", "a", "style", 5, "Fine.", "n1"),
                CheckPayload.sign(rev1.getPrivate(), "rev-1", "a", "idea", 31, "Fine.", "n1"),
                CheckPayload.sign(rev1.getPrivate(), "rev-1", "a", "idea", -1, "Fine.", "n1"),
                CheckPayload.sign(rev1.getPrivate(), "rev-1", "a", "idea", 5, "Fine.", "n2"),
                request("a", "   "), request("a", "x".repeat(CommentChecks.MAX_COMMENT + 1)), request("i".repeat(65), "Fine."),
                new CheckRequest("rev-1", "a", "idea", 5, "Changed.", "n1", good.signature()),
                new CheckRequest("rev-1", null, "idea", 5, "Fine.", "n1", good.signature())));
        bad.add(null);
        for (CheckRequest r : bad) {
            assertEquals(CheckAnswer.REFUSED, checks.check(r).state(), String.valueOf(r));
        }
        open = false;
        assertEquals(CheckAnswer.refused("no such round is open"), checks.check(good));
        work();
        assertEquals(0, asked.size());
        open = true;
        assertEquals(CheckAnswer.working(), checks.check(CheckPayload.sign(rev1.getPrivate(), "rev-1", "b", "idea", 30,
                "x".repeat(CommentChecks.MAX_COMMENT), "n1")), "the full mark and the longest comment are fine");
    }

    @Test
    void withoutAModelOrWithTooMuchWaitingTheHelperIsOffAndSaysSo() {
        CommentChecks none = new CommentChecks(this::round, id -> Optional.ofNullable(keys.get(id)), null, Runnable::run);
        assertEquals(CheckAnswer.off("the AI helper is not set up on this server"), none.check(request("a", "Fine.")));
        CommentChecks full = new CommentChecks(this::round, id -> Optional.ofNullable(keys.get(id)), helpers, task -> {
            throw new RejectedExecutionException();
        });
        assertEquals(CheckAnswer.off("the AI helper is busy"), full.check(request("a", "Fine.")));
        assertEquals(CheckAnswer.off("the AI helper is busy"), full.check(request("b", "Fine.")), "the judge is not stuck as \"at work\"");
    }
}
