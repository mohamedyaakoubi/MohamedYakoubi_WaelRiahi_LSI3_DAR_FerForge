package tn.fss.ferforge.common.record;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tn.fss.ferforge.common.crypto.Fingerprints;
import tn.fss.ferforge.common.json.CanonicalJson;

/**
 * The rule of the record's chain (design section 4, F10), in one place for the server, the audit
 * tool and the restore. Each record is one JSON line; its fingerprint is the SHA-256 of the
 * canonical JSON of its position, type, payload, server time and the previous fingerprint.
 */
public final class RecordChain {

    /** The "previous fingerprint" of the first record. */
    public static final String GENESIS = "0".repeat(64);

    /** One record with its place in the chain. */
    public record Link(long position, String type, Map<String, Object> payload, long serverMillis, String prevHash, String hash) {}

    private RecordChain() {}

    /** The record at {@code position} after the one whose fingerprint is {@code prev}. */
    public static Link link(long position, String type, Map<String, Object> payload, long serverMillis, String prev) {
        return new Link(position, type, Map.copyOf(payload), serverMillis, prev, hashOf(position, type, payload, serverMillis, prev));
    }

    public static String hashOf(long position, String type, Map<String, Object> payload, long serverMillis, String prev) {
        return Fingerprints.sha256Hex(CanonicalJson.bytes(body(position, type, payload, serverMillis, prev)));
    }

    /** The line written to the record file and to the off-site copy. */
    public static String line(Link link) {
        Map<String, Object> line = new LinkedHashMap<>(body(link.position(), link.type(), link.payload(), link.serverMillis(),
                link.prevHash()));
        line.put("hash", link.hash());
        return CanonicalJson.write(line);
    }

    /** Reads one line; anything that is not a record is refused with an IllegalArgumentException. */
    @SuppressWarnings("unchecked")
    public static Link parse(String line) {
        Map<String, Object> map = CanonicalJson.read(line);
        if (!(map.get("position") instanceof Number position) || !(map.get("type") instanceof String type)
                || !(map.get("payload") instanceof Map<?, ?> payload) || !(map.get("serverMillis") instanceof Number millis)
                || !(map.get("prev") instanceof String prev) || !(map.get("hash") instanceof String hash)) {
            throw new IllegalArgumentException("not a record");
        }
        return new Link(position.longValue(), type, (Map<String, Object>) payload, millis.longValue(), prev, hash);
    }

    /**
     * Checks a whole chain from its first record: positions in order, each one after the previous
     * fingerprint, each fingerprint recomputed. The first bad record is named in an
     * IllegalStateException. Blank lines are skipped.
     */
    public static List<Link> verify(List<String> lines) {
        List<Link> links = new ArrayList<>();
        String prev = GENESIS;
        long position = 0;
        for (String line : lines) {
            if (line.isBlank()) {
                continue;
            }
            Link link;
            try {
                link = parse(line);
            } catch (IllegalArgumentException e) {
                throw new IllegalStateException("record " + position + " cannot be read");
            }
            if (link.position() != position || !link.prevHash().equals(prev)) {
                throw new IllegalStateException("record " + position + " does not follow record " + (position - 1));
            }
            if (!hashOf(link.position(), link.type(), link.payload(), link.serverMillis(), link.prevHash()).equals(link.hash())) {
                throw new IllegalStateException("record " + position + " does not match its fingerprint");
            }
            links.add(link);
            prev = link.hash();
            position++;
        }
        return links;
    }

    private static Map<String, Object> body(long position, String type, Map<String, Object> payload, long serverMillis, String prev) {
        return Map.of("position", position, "type", type, "payload", payload, "serverMillis", serverMillis, "prev", prev);
    }
}
