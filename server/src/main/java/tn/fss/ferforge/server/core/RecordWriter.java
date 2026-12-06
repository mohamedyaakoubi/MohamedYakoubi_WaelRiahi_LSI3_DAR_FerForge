package tn.fss.ferforge.server.core;

import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import tn.fss.ferforge.common.dto.SignedCommand;

/**
 * Writes each change to the record, with the server's time, before the change is applied in
 * memory (design section 4, ASVS v5.0.0-2.3.3): a crash in between leaves the record ahead, and the
 * next start rebuilds the state from it. While an organizer command is applied, every record it
 * writes carries that command with its signature, so the audit can show the organizer ordered it
 * (threat model T44). Not thread-safe on its own: the engine's lock guards it.
 */
final class RecordWriter {

    private final Journal journal;
    private final Clock clock;
    private Map<String, Object> command;

    RecordWriter(Journal journal, Clock clock) {
        this.journal = journal;
        this.clock = clock;
    }

    /** From now until {@link #endCommand}, records carry this signed command. */
    void beginCommand(SignedCommand signed) {
        command = Map.of("name", signed.name(), "argsJson", signed.argsJson(), "seq", signed.seq(),
                "signature", Base64.getEncoder().encodeToString(signed.signature()));
    }

    void endCommand() {
        command = null;
    }

    Journal.Entry append(String type, Map<String, Object> payload) {
        if (command == null) {
            return journal.append(type, payload, clock.wallMillis());
        }
        Map<String, Object> withCommand = new HashMap<>(payload);
        withCommand.put("command", command);
        return journal.append(type, withCommand, clock.wallMillis());
    }
}
