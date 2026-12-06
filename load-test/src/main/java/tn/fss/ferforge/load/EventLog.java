package tn.fss.ferforge.load;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.function.LongSupplier;

/**
 * One timed line per thing that happened during a load run (design N1, N2):
 * {@code micros,source,kind,who,key,value}. The time is the wall clock in microseconds since 1970,
 * so lines from several containers on one machine (one kernel clock) can be joined. Lines hold judge
 * ids, viewer numbers, record positions, times and short reasons; codes never reach this class
 * (threat model T91).
 */
final class EventLog implements AutoCloseable {

    static final String SEND = "send";          // who=judge, key=team
    static final String RECEIPT = "receipt";    // who=judge, key=record position, value=send-to-receipt ms
    static final String CALL = "call";          // who=judge, key=record position, value=the submit call alone, ms
    static final String REFUSED = "refused";    // who=judge, key=team, value=reason
    static final String ERROR = "error";        // who=judge or viewer, key=step, value=exception class
    static final String RANKING = "ranking";    // who=jms, key=ranking number (record position + 1)
    static final String BEAT = "beat";          // who=judge: its first heartbeat
    static final String PRESENCE = "presence";  // who=judge: first presence picture showing it online
    static final String DROPPED = "dropped";    // who=server, key=reason, value=count (last picture)
    static final String WS_OPEN = "ws-open";    // who=viewer
    static final String WS_EVENT = "ws-event";  // who=viewer, key=ranking number
    static final String WS_CLOSED = "ws-closed"; // who=viewer, key=close code
    static final String HTTP = "http";          // who=viewer, key=path, value=status:ms

    /** One line read back. */
    record Line(long micros, String source, String kind, String who, String key, String value) {}

    private final BufferedWriter out;
    private final String source;
    private final LongSupplier micros;

    EventLog(Path file, String source, LongSupplier micros) throws IOException {
        this.out = Files.newBufferedWriter(file, StandardCharsets.UTF_8);
        this.source = clean(source);
        this.micros = micros;
    }

    /** A log timed by the wall clock, in microseconds. */
    static EventLog open(Path file, String source) throws IOException {
        return new EventLog(file, source, EventLog::wallMicros);
    }

    static long wallMicros() {
        return ChronoUnit.MICROS.between(Instant.EPOCH, Instant.now());
    }

    synchronized void add(String kind, String who, String key, String value) {
        try {
            out.write(micros.getAsLong() + "," + source + "," + clean(kind) + "," + clean(who) + "," + clean(key) + ","
                    + clean(value));
            out.newLine();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** A field can hold no comma and no line break, so it can never make another field or line. */
    private static String clean(String text) {
        return text == null ? "" : text.replace(',', ';').replace('\n', ' ').replace('\r', ' ');
    }

    synchronized void flush() throws IOException {
        out.flush();
    }

    @Override
    public synchronized void close() throws IOException {
        out.close();
    }

    /** Reads a log back; a cut or malformed line (a process stopped while writing) is skipped. */
    static List<Line> read(Path file) throws IOException {
        List<Line> lines = new ArrayList<>();
        for (String text : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            String[] f = text.split(",", -1);
            if (f.length != 6 || !f[0].matches("\\d{1,19}")) {
                continue;
            }
            lines.add(new Line(Long.parseLong(f[0]), f[1], f[2], f[3], f[4], f[5]));
        }
        return lines;
    }
}
