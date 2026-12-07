package tn.fss.ferforge.common.presence;

import java.nio.charset.StandardCharsets;
import java.security.PrivateKey;
import java.util.Base64;
import java.util.Map;
import tn.fss.ferforge.common.crypto.Ed25519Keys;
import tn.fss.ferforge.common.json.CanonicalJson;
import tn.fss.ferforge.common.space.SpaceIds;

/**
 * One presence heartbeat (design F7; threat model T38 to T40): a judge's id and a sequence number,
 * signed with the judge's own key, sent as one small UDP packet every 2 s. The laptop's clock is
 * not part of it: only the server's own clock dates a heartbeat. The packet is canonical JSON of at
 * most {@link #MAX_BYTES} bytes.
 */
public record Heartbeat(String spaceId, String judgeId, long seq, byte[] signature) {

    public Heartbeat {
        spaceId = SpaceIds.orMain(spaceId);
    }

    /** A heartbeat in the main space. */
    public Heartbeat(String judgeId, long seq, byte[] signature) {
        this(SpaceIds.MAIN, judgeId, seq, signature);
    }

    /** Signs a heartbeat in the main space. */
    public static Heartbeat sign(PrivateKey judgeKey, String judgeId, long seq) {
        return sign(judgeKey, SpaceIds.MAIN, judgeId, seq);
    }

    public static byte[] signedBytes(String judgeId, long seq) {
        return signedBytes(SpaceIds.MAIN, judgeId, seq);
    }

    /** The server's presence port on the private network. */
    public static final int PORT = 9876;

    /** A larger packet is dropped before anything else is read. */
    public static final int MAX_BYTES = 512;

    private static final int MAX_ID = 64;

    /** The main space's heartbeat has no space field, as before spaces existed; any other names its space. */
    public static byte[] signedBytes(String spaceId, String judgeId, long seq) {
        Map<String, Object> fields = new java.util.HashMap<>(Map.of("type", "heartbeat", "judgeId", judgeId, "seq", seq));
        if (!SpaceIds.MAIN.equals(SpaceIds.orMain(spaceId))) {
            fields.put("space", spaceId);
        }
        return CanonicalJson.bytes(fields);
    }

    public static Heartbeat sign(PrivateKey judgeKey, String spaceId, String judgeId, long seq) {
        return new Heartbeat(spaceId, judgeId, seq, Ed25519Keys.sign(judgeKey, signedBytes(spaceId, judgeId, seq)));
    }

    /** True only if the judge's key signed exactly this space, id and sequence number. */
    public boolean verify(String judgePublicKeyBase64) {
        return Ed25519Keys.verify(judgePublicKeyBase64, signedBytes(spaceId, judgeId, seq), signature);
    }

    public byte[] toPacket() {
        Map<String, Object> fields = new java.util.HashMap<>(Map.of("type", "heartbeat", "judgeId", judgeId, "seq", seq,
                "signature", Base64.getEncoder().encodeToString(signature)));
        if (!SpaceIds.MAIN.equals(spaceId)) {
            fields.put("space", spaceId);
        }
        return CanonicalJson.bytes(fields);
    }

    /** Reads a packet; anything that is not a well-formed heartbeat is refused with an IllegalArgumentException. */
    public static Heartbeat parse(byte[] packet, int length) {
        if (length > MAX_BYTES) {
            throw new IllegalArgumentException("packet too large");
        }
        Map<String, Object> m = CanonicalJson.read(new String(packet, 0, length, StandardCharsets.UTF_8));
        if (!"heartbeat".equals(m.get("type")) || !(m.get("judgeId") instanceof String judgeId) || judgeId.isEmpty()
                || judgeId.length() > MAX_ID || !(m.get("seq") instanceof Number seq) || !(m.get("signature") instanceof String text)) {
            throw new IllegalArgumentException("not a heartbeat");
        }
        String space = SpaceIds.MAIN;
        if (m.containsKey("space")) {
            if (!(m.get("space") instanceof String named) || !SpaceIds.valid(named) || SpaceIds.MAIN.equals(named)) {
                throw new IllegalArgumentException("not a heartbeat");
            }
            space = named;
        }
        byte[] signature = Base64.getDecoder().decode(text);
        if (signature.length != 64) {
            throw new IllegalArgumentException("a signature has 64 bytes");
        }
        return new Heartbeat(space, judgeId, seq.longValue(), signature);
    }
}
