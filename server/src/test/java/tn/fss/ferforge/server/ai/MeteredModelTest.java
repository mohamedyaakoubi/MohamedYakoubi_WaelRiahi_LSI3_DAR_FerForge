package tn.fss.ferforge.server.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * F15 and the S8 threat rows: every model call is checked against the caps BEFORE it is made, using
 * its worst case, and written to a ledger of numbers after; the same press is counted once; an
 * unknown model is refused.
 */
class MeteredModelTest {

    @TempDir
    Path dir;

    private final AtomicInteger calls = new AtomicInteger();
    private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-06T10:00:00Z"));
    private ModelClient model = prompt -> {
        calls.incrementAndGet();
        return new ModelClient.Reply("ok", 1_000, 200);
    };

    private MeteredModel metered(Caps caps) throws Exception {
        return new MeteredModel(model, Ledger.open(dir.resolve("ai-ledger.jsonl")), caps, now::get);
    }

    private static ModelClient.Prompt prompt(int letters, int maxOutput) {
        return new ModelClient.Prompt("gemini-3.8-flash", "You check comments.", "x".repeat(letters), maxOutput);
    }

    @Test
    void aCallInsideTheCapsIsMadeAndItsRealUseIsWrittenDown() throws Exception {
        MeteredModel m = metered(new Caps(1.0, 0.5, 0.1, 1.0));
        ModelClient.Reply reply = m.generate("press-1", "rev-1", "comment-check", prompt(300, 500));
        assertEquals("ok", reply.text());
        assertEquals(1, calls.get());
        // 1,000 input tokens at $0.825 per million and 200 output tokens at $4.125 (the eu price until 2026-12-31)
        assertEquals(0.000825 + 0.000825, m.ledger().spent(), 1e-12);
        assertEquals(m.ledger().spent(), m.ledger().spentBy("rev-1"), 1e-12);
    }

    @Test
    void theWorstCaseIsCheckedBeforeTheCallSoTheLastCallCannotPassTheCap() throws Exception {
        // worst case of this prompt: 10,007 input tokens * 0.825e-6 + 8,000 output * 4.125e-6 = 0.0413 dollars
        MeteredModel m = metered(new Caps(0.03, 1.0, 1.0, 1.0));
        BudgetExceeded e = assertThrows(BudgetExceeded.class, () -> m.generate("p", "rev-1", "digest", prompt(30_000, 8_000)));
        assertTrue(e.getMessage().startsWith("the total AI budget is 0.0300 dollars"), e.getMessage());
        assertEquals(0, calls.get(), "refused before the call");
    }

    @Test
    void theDailyCapAndEachPersonsCapAreKeptToo() throws Exception {
        MeteredModel m = metered(new Caps(10.0, 0.0016, 0.0016, 1.0));
        m.generate("a", "rev-1", "comment-check", prompt(30, 100));
        BudgetExceeded perPerson = assertThrows(BudgetExceeded.class, () -> m.generate("b", "rev-1", "comment-check", prompt(30, 100)));
        assertTrue(perPerson.getMessage().contains("rev-1"), perPerson.getMessage());
        BudgetExceeded perDay = assertThrows(BudgetExceeded.class, () -> m.generate("c", "rev-2", "comment-check", prompt(30, 100)));
        assertTrue(perDay.getMessage().startsWith("today's AI budget"), perDay.getMessage());
        now.set(Instant.parse("2026-12-07T00:00:01Z")); // a new day in UTC
        m.generate("d", "rev-2", "comment-check", prompt(30, 100));
        assertEquals(2, calls.get());
    }

    @Test
    void theOrganizerHasACapOfTheirOwn() throws Exception {
        MeteredModel m = metered(new Caps(1.0, 1.0, 0.0, 1.0));
        m.generate("a", Caps.ORGANIZER, "digest", prompt(30, 100));
        assertThrows(BudgetExceeded.class, () -> m.generate("b", "rev-1", "comment-check", prompt(30, 100)));
        MeteredModel other = metered(new Caps(1.0, 1.0, 1.0, 0.0));
        assertTrue(assertThrows(BudgetExceeded.class, () -> other.generate("c", Caps.ORGANIZER, "digest", prompt(30, 100)))
                .getMessage().startsWith("the AI budget of the organizer is 0.0000 dollars"));
    }

    @Test
    void theSamePressIsCountedOnce() throws Exception {
        MeteredModel m = metered(new Caps(1.0, 1.0, 1.0, 1.0));
        ModelClient.Reply first = m.generate("press-7", "rev-1", "comment-check", prompt(30, 100));
        ModelClient.Reply again = m.generate("press-7", "rev-1", "comment-check", prompt(30, 100));
        assertEquals(first, again);
        assertEquals(1, calls.get());
        assertEquals(1, m.ledger().calls());
    }

    @Test
    void anotherPersonWithTheSameRequestIdNeverGetsTheFirstPersonsAnswer() throws Exception {
        MeteredModel m = metered(new Caps(1.0, 1.0, 1.0, 1.0));
        m.generate("press-7", "rev-1", "comment-check", prompt(30, 100));
        m.generate("press-7", "rev-2", "comment-check", prompt(30, 100));
        m.generate("press-7", "rev-1", "digest", prompt(30, 100));
        assertEquals(3, calls.get());
    }

    /** A model whose answers wait until the test lets them go. */
    private java.util.concurrent.CountDownLatch slowModel() {
        java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1);
        model = prompt -> {
            calls.incrementAndGet();
            go.await();
            return new ModelClient.Reply("ok", 10, 10);
        };
        return go;
    }

    private void waitForCalls(int expected) throws InterruptedException {
        for (int i = 0; i < 500 && calls.get() < expected; i++) {
            Thread.sleep(10);
        }
        assertEquals(expected, calls.get());
    }

    @Test
    void slowCallsRunSideBySideAndWhatIsOnItsWayCountsAgainstTheCap() throws Exception {
        java.util.concurrent.CountDownLatch go = slowModel();
        // one call may cost 1,000 * 4.125e-6 and a little input, about 0.0041: two fit under 0.009, a third does not
        MeteredModel m = metered(new Caps(0.009, 1.0, 1.0, 1.0));
        try (var threads = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var a = threads.submit(() -> m.generate("a", "rev-1", "comment-check", prompt(30, 1_000)));
            var b = threads.submit(() -> m.generate("b", "rev-2", "comment-check", prompt(30, 1_000)));
            waitForCalls(2); // the second did not wait for the first answer
            assertThrows(BudgetExceeded.class, () -> m.generate("c", "rev-3", "comment-check", prompt(30, 1_000)));
            go.countDown();
            a.get();
            b.get();
        }
        m.generate("c", "rev-3", "comment-check", prompt(30, 1_000)); // the real costs were small: there is room again
        assertEquals(3, calls.get());
    }

    @Test
    void aSecondPressWhileTheAnswerIsOnItsWayWaitsForThatAnswer() throws Exception {
        java.util.concurrent.CountDownLatch go = slowModel();
        MeteredModel m = metered(new Caps(1.0, 1.0, 1.0, 1.0));
        try (var threads = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var first = threads.submit(() -> m.generate("press", "rev-1", "comment-check", prompt(30, 100)));
            waitForCalls(1);
            var second = threads.submit(() -> m.generate("press", "rev-1", "comment-check", prompt(30, 100)));
            Thread.sleep(100);
            go.countDown();
            assertEquals(first.get(), second.get());
        }
        assertEquals(1, calls.get());
        assertEquals(1, m.ledger().calls());
    }

    @Test
    void afterAFailureThePersonMayPressAgain() throws Exception {
        model = prompt -> {
            if (calls.incrementAndGet() == 1) {
                throw new java.io.IOException("UNAVAILABLE");
            }
            return new ModelClient.Reply("ok", 10, 10);
        };
        MeteredModel m = metered(new Caps(1.0, 1.0, 1.0, 1.0));
        assertThrows(java.io.IOException.class, () -> m.generate("press", "rev-1", "comment-check", prompt(30, 100)));
        assertEquals("ok", m.generate("press", "rev-1", "comment-check", prompt(30, 100)).text());
        assertEquals(2, m.ledger().calls());
    }

    @Test
    void aFailedCallCountsAtItsWorstCaseBecauseItMayHaveBeenBilled() throws Exception {
        model = prompt -> {
            throw new java.io.IOException("the answer was lost");
        };
        MeteredModel m = metered(new Caps(1.0, 1.0, 1.0, 1.0));
        assertThrows(java.io.IOException.class, () -> m.generate("p", "rev-1", "digest", prompt(281, 1_000)));
        // 300 bytes of prompt are 101 tokens at most, plus the 1,000 output tokens allowed
        assertEquals(101 * 0.825e-6 + 1_000 * 4.125e-6, m.ledger().spent(), 1e-12);
    }

    @Test
    void lettersOutsideEnglishCountByTheirBytes() throws Exception {
        MeteredModel m = metered(new Caps(0.0002, 1.0, 1.0, 1.0));
        String arabic = "م".repeat(400); // 400 letters, 800 bytes: 274 tokens with the instructions, not 140
        assertThrows(BudgetExceeded.class, () -> m.generate("p", "rev-1", "digest",
                new ModelClient.Prompt("gemini-3.8-flash", "You check comments.", arabic, 1)), "0.00023 dollars is over the cap; counted by letters it would have passed");
    }

    @Test
    void aModelWithoutAKnownPriceIsRefusedBeforeAnyCall() throws Exception {
        MeteredModel m = metered(new Caps(1.0, 1.0, 1.0, 1.0));
        ModelClient.Prompt other = new ModelClient.Prompt("gemini-9-ultra", "s", "t", 10);
        assertEquals("no price is known for gemini-9-ultra: the call is refused",
                assertThrows(BudgetExceeded.class, () -> m.generate("p", "rev-1", "digest", other)).getMessage());
        assertEquals(0, calls.get());
    }

    @Test
    void aFailedCallIsWrittenDownAndTheLedgerSurvivesARestart() throws Exception {
        model = prompt -> {
            calls.incrementAndGet();
            throw new java.io.IOException("RESOURCE_EXHAUSTED");
        };
        MeteredModel m = metered(new Caps(1.0, 1.0, 1.0, 1.0));
        assertThrows(java.io.IOException.class, () -> m.generate("p", "rev-1", "digest", prompt(30, 100)));
        model = prompt -> new ModelClient.Reply("ok", 3_000, 1_000);
        MeteredModel ok = metered(new Caps(1.0, 1.0, 1.0, 1.0));
        ok.generate("q", Caps.ORGANIZER, "digest", prompt(30, 100));
        Ledger reopened = Ledger.open(dir.resolve("ai-ledger.jsonl"));
        assertEquals(2, reopened.calls());
        assertEquals(ok.ledger().spent(), reopened.spent(), 1e-12);
        String text = Files.readString(dir.resolve("ai-ledger.jsonl"), StandardCharsets.UTF_8);
        assertTrue(text.contains("\"outcome\":\"IOException\""), text);
        assertFalse(text.contains("You check comments") || text.contains("xxxxx"), "numbers only: no prompt and no answer in the ledger");
    }

    @Test
    void thePriceDoublesFromTheFirstOfJanuary2027() {
        assertEquals(0.825, Prices.of("gemini-3.8-flash", Instant.parse("2026-12-31T23:59:59Z")).inputPerMillion());
        assertEquals(1.65, Prices.of("gemini-3.8-flash", Instant.parse("2027-01-01T00:00:00Z")).inputPerMillion());
        assertEquals(8.25, Prices.of("gemini-3.8-flash", Instant.parse("2027-01-01T00:00:00Z")).outputPerMillion());
    }
}
