package tn.fss.ferforge.server.anchor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tn.fss.ferforge.common.record.Anchor;
import tn.fss.ferforge.server.core.Journal;

/** F11 and threat model T50, T52: the head goes to the ledger every few seconds and at once at round events, off the live path. */
class AnchorWorkerTest {

    @TempDir
    Path dir;

    private Journal journal;
    private final List<Anchor> sent = new ArrayList<>();
    private boolean down;
    private final AnchorSender sender = message -> {
        if (down) {
            throw new java.io.IOException("UNAVAILABLE");
        }
        sent.add(Anchor.parse(message));
        return sent.size();
    };

    @BeforeEach
    void setUp() throws Exception {
        journal = Journal.open(dir.resolve("journal.jsonl"));
    }

    @AfterEach
    void tearDown() throws Exception {
        journal.close();
    }

    private void add(String type) {
        journal.append(type, Map.of("n", journal.size()), 1_000L);
    }

    @Test
    void theHeadIsAnchoredAtOnceThenAtMostEveryTenSeconds() {
        add("score");
        AnchorWorker worker = new AnchorWorker(journal, "s6-demo", sender);
        worker.tick(0);
        assertEquals(List.of(new Anchor("s6-demo", 0, journal.headHash())), sent);
        add("score");
        worker.tick(5_000);
        assertEquals(1, sent.size(), "a plain score waits for the next regular anchor");
        worker.tick(10_000);
        assertEquals(new Anchor("s6-demo", 1, journal.headHash()), sent.get(1));
        assertEquals("anchored up to record 1 (ledger message 2)", worker.state());
    }

    @Test
    void roundEventsAreAnchoredAtOnce() {
        add("score");
        AnchorWorker worker = new AnchorWorker(journal, "e", sender);
        worker.tick(0);
        for (String round : List.of("round-opened", "round-extended", "round-closed")) {
            add("score");
            add(round);
            worker.tick(1_000 + sent.size());
            assertEquals(journal.size() - 1, sent.get(sent.size() - 1).position(), round + " is anchored at once");
        }
    }

    @Test
    void nothingIsSentWhenTheRecordDidNotGrow() {
        add("score");
        AnchorWorker worker = new AnchorWorker(journal, "e", sender);
        worker.tick(0);
        for (long t = 10_000; t < 600_000; t += 10_000) {
            worker.tick(t);
        }
        assertEquals(1, sent.size(), "one anchor; the ledger is not asked again for the same head");
    }

    @Test
    void whenHederaIsDownTheWorkerWaitsLongerEachTimeThenCatchesUp() {
        add("score");
        down = true;
        AnchorWorker worker = new AnchorWorker(journal, "e", sender);
        worker.tick(0);
        assertTrue(worker.state().startsWith("Hedera does not answer; next try in 1 s"), worker.state());
        worker.tick(500);
        assertTrue(worker.state().contains("next try in 1 s"), "no new try before the wait is over");
        worker.tick(1_000);
        assertTrue(worker.state().contains("next try in 2 s"), worker.state());
        for (long t = 2_000; t < 600_000; t += 1_000) {
            worker.tick(t);
        }
        assertTrue(worker.state().contains("next try in 60 s"), "the wait stops growing at 60 s: " + worker.state());
        down = false;
        add("score");
        worker.tick(700_000);
        assertEquals(new Anchor("e", 1, journal.headHash()), sent.get(0), "one anchor covers every record before it");
    }

    @Test
    void theRegularAnchorComesAtExactlyTenSecondsNotBefore() {
        add("score");
        AnchorWorker worker = new AnchorWorker(journal, "e", sender);
        worker.tick(100_000);
        add("score");
        worker.tick(100_000 + AnchorWorker.EVERY_MILLIS - 1);
        assertEquals(1, sent.size(), "one millisecond early");
        worker.tick(100_000 + AnchorWorker.EVERY_MILLIS);
        assertEquals(2, sent.size());
    }

    @Test
    void aRetryComesAtExactlyTheEndOfTheWait() {
        add("score");
        down = true;
        AnchorWorker worker = new AnchorWorker(journal, "e", sender);
        worker.tick(0);
        down = false;
        worker.tick(999);
        assertEquals(0, sent.size(), "still waiting");
        worker.tick(1_000);
        assertEquals(1, sent.size());
    }

    @Test
    void anEmptyRecordIsNotAnchored() {
        AnchorWorker worker = new AnchorWorker(journal, "e", sender);
        worker.tick(0);
        assertEquals(List.of(), sent);
        assertEquals("nothing to anchor yet", worker.state());
    }
}
