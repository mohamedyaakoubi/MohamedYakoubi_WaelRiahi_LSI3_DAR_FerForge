package tn.fss.ferforge.server.ai;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import tn.fss.ferforge.common.crypto.Fingerprints;
import tn.fss.ferforge.common.dto.CommandResult;
import tn.fss.ferforge.server.core.DigestBook;
import tn.fss.ferforge.server.core.Engine;

/**
 * Drafts a team's feedback digest with the AI for the organizer (design F14 b; threat model T71 to
 * T74). The model may think longer than a remote call may last, so the command answers "working"
 * at once and the same command sent again gets the draft. The draft is never recorded: the
 * organizer reads it, with the comments its sentences cite, and approves it by its fingerprint.
 */
public final class DigestService {

    /** Where the comments come from, and where a finished draft is noted (the engine). */
    public interface Source {
        long recordSize();

        Map<String, String> comments(String roundId, String teamId);

        void note(String roundId, String teamId, List<Map<String, String>> sentences, long basedOnRecords);
    }

    /** The AI helper that drafts (AiHelpers::digest). */
    @FunctionalInterface
    public interface Drafter {
        AiHelpers.Digest digest(String requestId, String teamId, Map<String, String> comments) throws Exception;
    }

    private final Source source; // null when the AI is off
    private final Drafter drafter;
    private final Executor runner;
    private final Map<String, CommandResult> results = new HashMap<>(); // key -> last result
    private final Set<String> running = new HashSet<>(); // round|team with a draft under way

    DigestService(Source source, Drafter drafter, Executor runner) {
        this.source = source;
        this.drafter = drafter;
        this.runner = runner;
    }

    public static DigestService through(AiHelpers helpers, Engine engine) {
        Executor one = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new SynchronousQueue<>(),
                Thread.ofPlatform().name("digest").daemon().factory());
        Source source = new Source() {
            @Override
            public long recordSize() {
                return engine.recordSize();
            }

            @Override
            public Map<String, String> comments(String roundId, String teamId) {
                return engine.digestComments(roundId, teamId);
            }

            @Override
            public void note(String roundId, String teamId, List<Map<String, String>> sentences, long basedOnRecords) {
                engine.noteDigestDraft(roundId, teamId, sentences, basedOnRecords);
            }
        };
        return new DigestService(source, helpers::digest, one);
    }

    /** A server without the AI helper: the organizer writes digests by hand. */
    public static DigestService off() {
        return new DigestService(null, null, null);
    }

    static CommandResult working(String teamId) {
        return CommandResult.done("digest of team " + teamId + ": the AI is drafting; send the command again", Map.of("state", "working"));
    }

    public CommandResult draft(String roundId, String teamId) {
        if (source == null) {
            return CommandResult.refused("the AI helper is not set up on this server");
        }
        long size = source.recordSize(); // before the comments: a later evaluation then makes the draft stale, never fresh
        Map<String, String> comments;
        try {
            comments = source.comments(roundId, teamId);
        } catch (RuntimeException e) {
            return CommandResult.refused(e.getMessage());
        }
        if (comments.isEmpty()) {
            return CommandResult.refused("team " + teamId + " has no comment in round " + roundId);
        }
        String round = roundId + "|" + teamId;
        String key = round + "@" + size;
        synchronized (this) {
            if (results.containsKey(key)) {
                return results.get(key);
            }
            if (running.contains(round)) {
                return working(teamId);
            }
            running.add(round);
        }
        try {
            runner.execute(() -> finish(roundId, teamId, round, key, size, comments));
        } catch (RejectedExecutionException e) {
            synchronized (this) {
                running.remove(round);
            }
            return CommandResult.refused("another digest is being drafted; try again when it is done");
        }
        synchronized (this) {
            return results.getOrDefault(key, working(teamId));
        }
    }

    private void finish(String roundId, String teamId, String round, String key, long size, Map<String, String> comments) {
        CommandResult result = CommandResult.refused("the AI draft failed; write the digest by hand");
        try {
            result = drafted(roundId, teamId, size, comments);
        } finally {
            synchronized (this) {
                results.keySet().removeIf(k -> k.startsWith(round + "@")); // one draft per team: the newest
                results.put(key, result);
                running.remove(round);
            }
        }
    }

    private CommandResult drafted(String roundId, String teamId, long size, Map<String, String> comments) {
        String requestId = Fingerprints.sha256Hex((roundId + "|" + teamId + "|" + size).getBytes(StandardCharsets.UTF_8));
        AiHelpers.Digest digest;
        try {
            digest = drafter.digest(requestId, teamId, comments);
        } catch (BudgetExceeded e) {
            return CommandResult.refused("the AI helper is off for now (a spending cap is reached); write the digest by hand");
        } catch (Exception e) {
            return CommandResult.refused("the AI draft could not be read; write the digest by hand");
        }
        List<Map<String, String>> sentences = digest.sentences().stream()
                .map(s -> Map.of("text", s.text(), "source", s.source())).toList();
        source.note(roundId, teamId, sentences, size);
        Map<String, String> data = new LinkedHashMap<>();
        for (int i = 0; i < sentences.size(); i++) {
            String cited = sentences.get(i).get("source");
            data.put("sentence-" + (i + 1), sentences.get(i).get("text") + " [" + cited + "]");
            data.put("comment-" + cited, comments.get(cited)); // so the organizer can check each sentence against its source
        }
        data.put("dropped", String.valueOf(digest.dropped()));
        data.put("label", digest.label());
        data.put("digestHash", DigestBook.fingerprint(roundId, teamId, sentences));
        return CommandResult.done("digest of team " + teamId + " in round " + roundId + ": " + sentences.size() + " sentences, "
                + digest.dropped() + " dropped for lack of a real source; approve it with its fingerprint", data);
    }
}
