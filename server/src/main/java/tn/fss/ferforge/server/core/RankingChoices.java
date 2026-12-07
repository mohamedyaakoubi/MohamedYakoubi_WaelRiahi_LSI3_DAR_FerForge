package tn.fss.ferforge.server.core;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * Which ranking counts for each round, raw or adjusted: the organizer's choice, written to the
 * record (design F12, threat model T57). A choice cites the fingerprint of an analysis this server
 * made of the round's final scores, and a round gets one choice. It changes no score and no
 * ranking. Not thread-safe on its own: the engine's lock guards it.
 */
final class RankingChoices {

    private record Report(String hash, long basedOnRecords, boolean adjustedKnown) {}

    private static final Set<String> RANKINGS = Set.of("raw", "adjusted");
    /** The records that change what an analysis is made from. */
    private static final Set<String> SCORE_CHANGES = Set.of("score", "team-on-time");

    private final RecordWriter record;
    private final Journal journal;
    private final EventState state;
    private final Map<String, Report> reports = new HashMap<>(); // in memory: after a restart, the analysis is run again
    private final Map<String, String> chosen = new HashMap<>();

    RankingChoices(RecordWriter record, Journal journal, EventState state) {
        this.record = record;
        this.journal = journal;
        this.state = state;
    }

    void noteReport(String roundId, String hash, long basedOnRecords, boolean adjustedKnown) {
        reports.put(roundId, new Report(hash, basedOnRecords, adjustedKnown));
    }

    /** "raw", "adjusted", or "" before the choice. */
    String chosen(String roundId) {
        return chosen.getOrDefault(roundId, "");
    }

    void choose(String roundId, String ranking, String reportHash, String reason, long seq) {
        if (!RANKINGS.contains(ranking)) {
            throw new Refusal("ranking must be raw or adjusted");
        }
        if (!state.roundInEvent(roundId)) {
            throw new Refusal("unknown round " + roundId);
        }
        if (state.roundOpen() && state.round().id().equals(roundId)) {
            throw new Refusal("round " + roundId + " is still open");
        }
        if (chosen.containsKey(roundId)) {
            throw new Refusal("the ranking of round " + roundId + " was already chosen: " + chosen.get(roundId));
        }
        Report report = reports.get(roundId);
        if (report == null) {
            throw new Refusal("run the fairness analysis of round " + roundId + " first");
        }
        if (!report.hash().equals(reportHash)) {
            throw new Refusal("that is not the fingerprint of the last analysis of round " + roundId);
        }
        if (scoresChangedSince(report.basedOnRecords(), roundId)) {
            throw new Refusal("the scores changed after that analysis; run it again");
        }
        if (ranking.equals("adjusted") && !report.adjustedKnown()) {
            throw new Refusal("that analysis has no adjusted ranking (the design is not connected)");
        }
        Map<String, Object> payload = Map.of("seq", seq, "roundId", roundId, "ranking", ranking, "reportHash", reportHash,
                "basedOnRecords", report.basedOnRecords(), "reason", reason);
        record.append("ranking-chosen", payload);
        replay(payload);
    }

    /**
     * Whether a score or a deadline point was recorded after the analysis, between this round's
     * opening and the next one's: the part of the record the analysis reads ({@code FairnessInput}).
     */
    private boolean scoresChangedSince(long position, String roundId) {
        boolean inRound = false;
        for (Journal.Entry entry : journal.entries()) {
            if (entry.type().equals("round-opened")) {
                inRound = roundId.equals(entry.payload().get("roundId"));
            } else if (inRound && entry.position() >= position && SCORE_CHANGES.contains(entry.type())) {
                return true;
            }
        }
        return false;
    }

    void replay(Map<String, Object> p) {
        chosen.put((String) p.get("roundId"), (String) p.get("ranking"));
    }
}
