package tn.fss.ferforge.server.core;

import java.util.Map;

/**
 * Writes each change to the record, with the server's time, before the change is applied in
 * memory (design section 4, ASVS v5.0.0-2.3.3): a crash in between leaves the record ahead, and the
 * next start rebuilds the state from it.
 */
final class RecordWriter {

    private final Journal journal;
    private final Clock clock;

    RecordWriter(Journal journal, Clock clock) {
        this.journal = journal;
        this.clock = clock;
    }

    Journal.Entry append(String type, Map<String, Object> payload) {
        return journal.append(type, payload, clock.wallMillis());
    }
}
