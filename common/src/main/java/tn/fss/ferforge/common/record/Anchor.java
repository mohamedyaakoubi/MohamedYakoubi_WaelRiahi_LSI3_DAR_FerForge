package tn.fss.ferforge.common.record;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import tn.fss.ferforge.common.json.CanonicalJson;

/**
 * One anchor on the Hedera testnet (design F11; threat model T49 to T51): the event's name, a
 * record position and that record's fingerprint, as one canonical JSON message. Nothing else is
 * ever on the ledger: no score, no name, no comment. One message of at most {@value #MAX_BYTES}
 * bytes, so the ledger never splits it.
 */
public record Anchor(String event, long position, String head) {

    /** The Hedera SDK splits longer messages into chunks; an anchor must stay one message. */
    public static final int MAX_BYTES = 1024;

    private static final Pattern EVENT = Pattern.compile("[A-Za-z0-9-]{1,40}");
    private static final Pattern HEX64 = Pattern.compile("[0-9a-f]{64}");
    private static final Set<String> FIELDS = Set.of("type", "event", "position", "head");

    public Anchor {
        if (event == null || !EVENT.matcher(event).matches() || position < 0 || head == null || !HEX64.matcher(head).matches()) {
            throw new IllegalArgumentException("an anchor needs a plain event name, a position and a SHA-256 fingerprint");
        }
    }

    public byte[] toMessage() {
        return CanonicalJson.bytes(Map.of("type", "anchor", "event", event, "position", position, "head", head));
    }

    /** Reads a ledger message; anything that is not exactly an anchor is refused. */
    public static Anchor parse(byte[] message) {
        if (message.length > MAX_BYTES) {
            throw new IllegalArgumentException("message too large");
        }
        Map<String, Object> m;
        try {
            m = CanonicalJson.read(new String(message, StandardCharsets.UTF_8));
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("not an anchor");
        }
        if (!m.keySet().equals(FIELDS) || !"anchor".equals(m.get("type")) || !(m.get("event") instanceof String event)
                || !(m.get("position") instanceof Number position) || !(m.get("head") instanceof String head)) {
            throw new IllegalArgumentException("not an anchor");
        }
        return new Anchor(event, position.longValue(), head);
    }
}
