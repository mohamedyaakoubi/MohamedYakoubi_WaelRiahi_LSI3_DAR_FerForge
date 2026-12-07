package tn.fss.ferforge.server.core;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Feedback digests per team (design F14 b; threat model T73, T74). The AI only drafts; the organizer
 * approves one exact draft, by its fingerprint, with a signed command written to the record. A
 * draft is made from the comments of a closed round and stays valid only while those comments
 * have not changed. Not thread-safe on its own: the engine's lock guards it.
 */
final class Digests {

    /** The comments a draft is made from, with neutral ids (never a judge's id: T72). */
    record Input(Map<String, String> comments, long basedOnRecords) {}

    private record Draft(String hash, List<Map<String, String>> sentences, long basedOnRecords) {}

    private final RecordWriter record;
    private final Journal journal;
    private final EventState state;
    private final FeedbackStore feedback;
    private final DigestBook book;
    private final Map<String, Draft> drafts = new HashMap<>(); // in memory: after a restart, a draft is asked again
    private final Map<String, String> approved = new HashMap<>();

    Digests(RecordWriter record, Journal journal, EventState state, FeedbackStore feedback, DigestBook book) {
        this.record = record;
        this.journal = journal;
        this.state = state;
        this.feedback = feedback;
        this.book = book;
    }

    /** Refuses a digest for an unknown or open round, or an unknown team. */
    void checkDraftable(String roundId, String teamId) {
        if (!state.requireEvent().teams().containsKey(teamId)) {
            throw new Refusal("unknown team " + teamId);
        }
        if (!state.roundInEvent(roundId)) {
            throw new Refusal("unknown round " + roundId);
        }
        if (state.roundOpen() && state.round().id().equals(roundId)) {
            throw new Refusal("round " + roundId + " is still open: comments are read after the close");
        }
    }

    /** The team's comments in the round, in record order, each with a neutral id c1, c2, ... */
    Input input(String roundId, String teamId) {
        checkDraftable(roundId, teamId);
        Map<String, String> comments = new LinkedHashMap<>();
        for (Journal.Entry entry : journal.entries()) {
            Map<String, Object> p = entry.payload();
            if (!entry.type().equals("score") || !roundId.equals(p.get("roundId")) || !teamId.equals(p.get("teamId"))) {
                continue;
            }
            feedback.get((String) p.get("scoreId")).ifPresent(words -> {
                new java.util.TreeMap<>(words.comments() == null ? Map.<String, String>of() : words.comments()).values()
                        .forEach(text -> add(comments, text));
                add(comments, words.works());
                add(comments, words.improve());
                new java.util.TreeMap<>(words.bonus() == null ? Map.<String, String>of() : words.bonus()).values()
                        .forEach(text -> add(comments, text));
            });
        }
        return new Input(comments, journal.size());
    }

    private static void add(Map<String, String> comments, String text) {
        if (text != null && !text.isBlank()) {
            comments.put("c" + (comments.size() + 1), text.strip());
        }
    }

    void noteDraft(String roundId, String teamId, List<Map<String, String>> sentences, long basedOnRecords) {
        drafts.put(roundId + "|" + teamId, new Draft(DigestBook.fingerprint(roundId, teamId, sentences), List.copyOf(sentences),
                basedOnRecords));
    }

    void approve(String roundId, String teamId, String hash, long seq) {
        checkDraftable(roundId, teamId);
        String key = roundId + "|" + teamId;
        if (approved.containsKey(key)) {
            throw new Refusal("the digest of team " + teamId + " in round " + roundId + " was already approved");
        }
        Draft draft = drafts.get(key);
        if (draft == null) {
            throw new Refusal("ask for a digest of team " + teamId + " in round " + roundId + " first");
        }
        if (!draft.hash().equals(hash)) {
            throw new Refusal("that is not the fingerprint of the last digest of team " + teamId);
        }
        if (scoredSince(roundId, teamId, draft.basedOnRecords())) {
            throw new Refusal("the comments changed after that digest; ask for it again");
        }
        if (draft.sentences().isEmpty()) {
            throw new Refusal("that digest has no sentence left to approve");
        }
        book.write(roundId, teamId, draft.sentences()); // the text first, then the record that names it
        Map<String, Object> payload = Map.of("seq", seq, "roundId", roundId, "teamId", teamId, "digestHash", hash,
                "sentences", draft.sentences().size());
        record.append("digest-approved", payload);
        replay(payload);
    }

    /** Whether an evaluation of the team in the round was recorded at or after {@code position}. */
    private boolean scoredSince(String roundId, String teamId, long position) {
        for (Journal.Entry entry : journal.entries()) {
            Map<String, Object> p = entry.payload();
            if (entry.position() >= position && entry.type().equals("score") && roundId.equals(p.get("roundId"))
                    && teamId.equals(p.get("teamId"))) {
                return true;
            }
        }
        return false;
    }

    void replay(Map<String, Object> p) {
        approved.put(p.get("roundId") + "|" + p.get("teamId"), (String) p.get("digestHash"));
    }

    boolean isApproved(String roundId, String teamId) {
        return approved.containsKey(roundId + "|" + teamId);
    }
}
