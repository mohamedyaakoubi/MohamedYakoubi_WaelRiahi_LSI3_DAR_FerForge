package tn.fss.ferforge.common.dto;

import java.io.Serializable;
import java.util.Map;

/** The answer to an organizer command: done or refused with a reason, and any values it returns. */
public record CommandResult(boolean ok, String message, Map<String, String> data) implements Serializable {

    public CommandResult {
        data = Map.copyOf(data);
    }

    public static CommandResult done(String message, Map<String, String> data) {
        return new CommandResult(true, message, data);
    }

    public static CommandResult refused(String reason) {
        return new CommandResult(false, reason, Map.of());
    }
}
