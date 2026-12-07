package tn.fss.ferforge.server.core;

import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import tn.fss.ferforge.common.crypto.Ed25519Keys;
import tn.fss.ferforge.common.dto.EnrollResult;

/**
 * Who may act (design F2, threat model T3, T15, T23): the organizer's key, bound once with the
 * bootstrap code, and each judge's key, bound once with a one-time code the organizer issued.
 * Codes are kept only as fingerprints; failed attempts are limited per client address
 * (ASVS v5.0.0-6.6.3). Not thread-safe on its own: the engine's lock guards it.
 */
final class Enrollment {

    record Judge(String publicKey, String ownTeam) {}

    private record IssuedCode(String judgeId, String ownTeam, long expiresAtMillis, boolean revoked, String usedByKey) {}

    static final int MAX_FAILED_PER_MINUTE = 10;
    static final int MAX_TRACKED_ADDRESSES = 10_000;
    private static final long MINUTE_NANOS = 60_000_000_000L;

    private final RecordWriter record;
    private final Clock clock;
    private final String organizerCodeHash;
    private final SecureRandom random = new SecureRandom();

    private String organizerKey;
    private final Map<String, IssuedCode> codes = new HashMap<>(); // by code fingerprint
    private final Map<String, String> codeOfJudge = new HashMap<>();
    private final Map<String, Judge> judges = new ConcurrentHashMap<>(); // also read without the engine's lock, by presence
    private final Map<String, Deque<Long>> failures = new HashMap<>();

    Enrollment(RecordWriter record, Clock clock, String organizerCodeHash) {
        this.record = record;
        this.clock = clock;
        this.organizerCodeHash = organizerCodeHash;
    }

    EnrollResult enrollOrganizer(String code, String publicKey, String host) {
        if (tooManyFailures(host)) {
            return new EnrollResult(false, "", "too many failed attempts; wait a minute");
        }
        if (code == null || organizerCodeHash == null || !Codes.sameHash(organizerCodeHash, Codes.hash(code))) {
            recordFailure(host);
            return new EnrollResult(false, "", "unknown or used code");
        }
        if (organizerKey != null) {
            return organizerKey.equals(publicKey) ? new EnrollResult(true, "organizer", "")
                    : new EnrollResult(false, "", "unknown or used code");
        }
        if (!validKey(publicKey)) {
            return new EnrollResult(false, "", "invalid public key");
        }
        record.append("organizer-enrolled", Map.of("publicKey", publicKey));
        organizerKey = publicKey;
        return new EnrollResult(true, "organizer", "");
    }

    /** Whether this space issued the code (used or not): routes a judge's enrollment to its space. */
    boolean issued(String code) {
        return code != null && codes.containsKey(Codes.hash(code));
    }

    /** Whether the code is this space's organizer code: routes an organizer's enrollment to its space. */
    boolean organizerCode(String code) {
        return code != null && organizerCodeHash != null && Codes.sameHash(organizerCodeHash, Codes.hash(code));
    }

    EnrollResult enrollJudge(String code, String publicKey, String host) {
        if (tooManyFailures(host)) {
            return new EnrollResult(false, "", "too many failed attempts; wait a minute");
        }
        IssuedCode issued = code == null ? null : codes.get(Codes.hash(code));
        if (issued == null || issued.revoked()) {
            recordFailure(host);
            return new EnrollResult(false, "", "unknown or used code");
        }
        if (issued.usedByKey() != null) {
            if (issued.usedByKey().equals(publicKey)) {
                return new EnrollResult(true, issued.judgeId(), ""); // the first answer was lost: same answer again
            }
            recordFailure(host);
            return new EnrollResult(false, "", "unknown or used code");
        }
        if (clock.wallMillis() > issued.expiresAtMillis()) {
            recordFailure(host);
            return new EnrollResult(false, "", "code expired");
        }
        if (!validKey(publicKey)) {
            return new EnrollResult(false, "", "invalid public key");
        }
        Map<String, Object> payload = Map.of("judgeId", issued.judgeId(), "publicKey", publicKey, "codeHash", Codes.hash(code));
        record.append("judge-enrolled", payload);
        replayEnrolled(payload);
        return new EnrollResult(true, issued.judgeId(), "");
    }

    Optional<String> organizerKey() {
        return Optional.ofNullable(organizerKey);
    }

    Optional<Judge> judge(String judgeId) {
        return judgeId == null ? Optional.empty() : Optional.ofNullable(judges.get(judgeId));
    }

    Collection<Judge> judges() {
        return judges.values();
    }

    /** The ids of the judges who enrolled. */
    Set<String> judgeIds() {
        return Set.copyOf(judges.keySet());
    }

    int codesIssued() {
        return codes.size();
    }

    /** A judge with a key, or with a code still usable, gets no second code. */
    void checkCanIssue(String judgeId) {
        if (judges.containsKey(judgeId) || hasLiveCode(judgeId)) {
            throw new Refusal("judge " + judgeId + " already has a code or is enrolled");
        }
    }

    /** Issues a code, records its fingerprint and returns the code, which is never stored. */
    String issue(String judgeId, String ownTeam, long expiresAtMillis, long seq) {
        String code = Codes.newCode(random);
        Map<String, Object> payload = Map.of("seq", seq, "judgeId", judgeId, "ownTeam", ownTeam,
                "codeHash", Codes.hash(code), "expiresAtMillis", expiresAtMillis);
        record.append("code-issued", payload);
        replayIssued(payload);
        return code;
    }

    void revoke(String judgeId, long seq) {
        String hash = codeOfJudge.get(judgeId);
        if (hash == null || codes.get(hash).usedByKey() != null || codes.get(hash).revoked()) {
            throw new Refusal("judge " + judgeId + " has no unused code");
        }
        Map<String, Object> payload = Map.of("seq", seq, "judgeId", judgeId);
        record.append("code-revoked", payload);
        replayRevoked(payload);
    }

    private boolean hasLiveCode(String judgeId) {
        String hash = codeOfJudge.get(judgeId);
        if (hash == null) {
            return false;
        }
        IssuedCode issued = codes.get(hash);
        return !issued.revoked() && clock.wallMillis() <= issued.expiresAtMillis();
    }

    private boolean tooManyFailures(String host) {
        Deque<Long> recent = failures.get(host);
        if (recent == null) {
            return false;
        }
        long now = clock.monotonicNanos();
        while (!recent.isEmpty() && now - recent.peekFirst() >= MINUTE_NANOS) {
            recent.pollFirst();
        }
        return recent.size() >= MAX_FAILED_PER_MINUTE;
    }

    /**
     * The table of failed attempts is bounded (threat model T23). When it is full, addresses with no
     * failure in the last minute go first, so a flood of stale addresses never lifts a live block;
     * only a flood of that many live addresses empties it, and guessing stays hopeless anyway
     * (a code has about 118 random bits).
     */
    private void recordFailure(String host) {
        if (failures.size() >= MAX_TRACKED_ADDRESSES && !failures.containsKey(host)) {
            long now = clock.monotonicNanos();
            failures.values().removeIf(times -> times.isEmpty() || now - times.peekLast() >= MINUTE_NANOS);
            if (failures.size() >= MAX_TRACKED_ADDRESSES) {
                failures.clear();
            }
        }
        failures.computeIfAbsent(host, h -> new ArrayDeque<>()).addLast(clock.monotonicNanos());
    }

    /** How many addresses the table of failed attempts holds (for tests). */
    int trackedAddresses() {
        return failures.size();
    }

    private static boolean validKey(String publicKey) {
        if (publicKey == null) {
            return false;
        }
        try {
            Ed25519Keys.decodePublic(publicKey);
            return true;
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            return false;
        }
    }

    // ------------------------------------------------------------------ rebuilding from the record

    /**
     * After an {@code event-ended} entry: the event's codes and judges are set aside, so an old code
     * or key cannot score the next event. The organizer stays enrolled.
     */
    void endEvent() {
        codes.clear();
        codeOfJudge.clear();
        judges.clear();
    }

    void replayOrganizer(Map<String, Object> p) {
        organizerKey = (String) p.get("publicKey");
    }

    void replayIssued(Map<String, Object> p) {
        String hash = (String) p.get("codeHash");
        codes.put(hash, new IssuedCode((String) p.get("judgeId"), (String) p.get("ownTeam"),
                ((Number) p.get("expiresAtMillis")).longValue(), false, null));
        codeOfJudge.put((String) p.get("judgeId"), hash);
    }

    void replayRevoked(Map<String, Object> p) {
        String hash = codeOfJudge.get((String) p.get("judgeId"));
        IssuedCode c = codes.get(hash);
        codes.put(hash, new IssuedCode(c.judgeId(), c.ownTeam(), c.expiresAtMillis(), true, c.usedByKey()));
    }

    void replayEnrolled(Map<String, Object> p) {
        String hash = (String) p.get("codeHash");
        IssuedCode c = codes.get(hash);
        String key = (String) p.get("publicKey");
        codes.put(hash, new IssuedCode(c.judgeId(), c.ownTeam(), c.expiresAtMillis(), c.revoked(), key));
        judges.put(c.judgeId(), new Judge(key, c.ownTeam()));
    }
}
