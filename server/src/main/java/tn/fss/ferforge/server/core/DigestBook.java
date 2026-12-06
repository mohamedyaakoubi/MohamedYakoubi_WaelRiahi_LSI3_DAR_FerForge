package tn.fss.ferforge.server.core;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import tn.fss.ferforge.common.crypto.Fingerprints;
import tn.fss.ferforge.common.json.CanonicalJson;

/**
 * The texts of the approved feedback digests (design F14 b), one JSON line each, kept apart from the
 * record like the comments they come from (threat model T26): the record holds only each digest's
 * fingerprint, which the organizer approved by a signed command (T74).
 */
public final class DigestBook implements AutoCloseable {

    private final FileChannel channel; // null in memory
    private final Map<String, List<Map<String, String>>> byTeam = new HashMap<>();

    private DigestBook(FileChannel channel) {
        this.channel = channel;
    }

    /** What a digest's fingerprint covers: its round, its team and its sentences with their sources. */
    public static String fingerprint(String roundId, String teamId, List<Map<String, String>> sentences) {
        Map<String, Object> covered = new LinkedHashMap<>();
        covered.put("roundId", roundId);
        covered.put("teamId", teamId);
        covered.put("sentences", sentences);
        return Fingerprints.sha256Hex(CanonicalJson.write(covered).getBytes(StandardCharsets.UTF_8));
    }

    @SuppressWarnings("unchecked")
    public static DigestBook open(Path file) throws IOException {
        DigestBook book = new DigestBook(FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.WRITE,
                StandardOpenOption.APPEND));
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            if (line.isBlank()) {
                continue;
            }
            Map<String, Object> map = CanonicalJson.read(line);
            String roundId = (String) map.get("roundId");
            String teamId = (String) map.get("teamId");
            List<Map<String, String>> sentences = (List<Map<String, String>>) map.get("sentences");
            if (!fingerprint(roundId, teamId, sentences).equals(map.get("hash"))) {
                throw new IllegalStateException("the digest of team " + teamId + " in round " + roundId + " does not match its fingerprint");
            }
            book.byTeam.put(roundId + "|" + teamId, List.copyOf(sentences));
        }
        return book;
    }

    public static DigestBook inMemory() {
        return new DigestBook(null);
    }

    /** Written to disk before the record names it, so the record never points to a missing text. */
    synchronized void write(String roundId, String teamId, List<Map<String, String>> sentences) {
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("roundId", roundId);
        line.put("teamId", teamId);
        line.put("hash", fingerprint(roundId, teamId, sentences));
        line.put("sentences", sentences);
        if (channel != null) {
            try {
                channel.write(ByteBuffer.wrap((CanonicalJson.write(line) + "\n").getBytes(StandardCharsets.UTF_8)));
                channel.force(true);
            } catch (IOException e) {
                throw new IllegalStateException("could not write the digest to disk", e);
            }
        }
        byTeam.put(roundId + "|" + teamId, List.copyOf(sentences));
    }

    /** The approved digest of a team in a round, if any. */
    public synchronized Optional<List<Map<String, String>>> approved(String roundId, String teamId) {
        return Optional.ofNullable(byTeam.get(roundId + "|" + teamId));
    }

    @Override
    public synchronized void close() throws IOException {
        if (channel != null) {
            channel.close();
        }
    }
}
