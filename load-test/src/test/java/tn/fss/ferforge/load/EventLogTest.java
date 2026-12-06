package tn.fss.ferforge.load;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** N1, N2 and threat model T91: one timed line per thing that happened, and nothing else. */
class EventLogTest {

    @TempDir
    Path dir;

    @Test
    void writesOneLinePerEventWithTheTimeInMicrosecondsAndReadsItBack() throws Exception {
        AtomicLong now = new AtomicLong(1_000_000);
        Path file = dir.resolve("judges-1.csv");
        try (EventLog log = new EventLog(file, "judges-1", now::get)) {
            log.add(EventLog.SEND, "judge-01", "team-a", "");
            now.addAndGet(42_500);
            log.add(EventLog.RECEIPT, "judge-01", "17", "42.5");
        }
        List<EventLog.Line> lines = EventLog.read(file);
        assertEquals(2, lines.size());
        assertEquals(new EventLog.Line(1_000_000, "judges-1", EventLog.SEND, "judge-01", "team-a", ""), lines.get(0));
        assertEquals(1_042_500, lines.get(1).micros());
        assertEquals("17", lines.get(1).key());
    }

    @Test
    void commasAndLineBreaksInAFieldCannotMakeExtraFieldsOrLines() throws Exception {
        Path file = dir.resolve("x.csv");
        try (EventLog log = new EventLog(file, "x", () -> 5)) {
            log.add(EventLog.ERROR, "judge-01", "send", "Connection refused,\nretry\r");
        }
        List<String> raw = Files.readAllLines(file, StandardCharsets.UTF_8);
        assertEquals(1, raw.size());
        assertEquals("Connection refused; retry ", EventLog.read(file).get(0).value());
    }

    @Test
    void manyThreadsWritingAtOnceLoseNoLine() throws Exception {
        Path file = dir.resolve("threads.csv");
        try (EventLog log = new EventLog(file, "t", System::nanoTime)) {
            Thread[] threads = new Thread[8];
            for (int t = 0; t < threads.length; t++) {
                int id = t;
                threads[t] = new Thread(() -> {
                    for (int i = 0; i < 500; i++) {
                        log.add(EventLog.WS_EVENT, "viewer-" + id, String.valueOf(i), "");
                    }
                });
                threads[t].start();
            }
            for (Thread thread : threads) {
                thread.join();
            }
        }
        assertEquals(4000, EventLog.read(file).size());
    }

    @Test
    void readingSkipsLinesThatAreCutOrMalformed() throws Exception {
        Path file = dir.resolve("cut.csv");
        Files.writeString(file, "10,s,send,judge-01,team-a,\nnot a line\n20,s,rec", StandardCharsets.UTF_8);
        assertEquals(1, EventLog.read(file).size());
    }
}
