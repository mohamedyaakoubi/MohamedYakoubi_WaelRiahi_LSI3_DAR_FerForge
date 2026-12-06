package tn.fss.ferforge.server.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.RejectedExecutionException;
import org.junit.jupiter.api.Test;
import tn.fss.ferforge.common.dto.CommandResult;
import tn.fss.ferforge.server.core.DigestBook;

/** Design F14 b and threat model T70 to T74: drafting a digest without blocking, and what the organizer sees. */
class DigestServiceTest {

    private final Map<String, String> comments = new LinkedHashMap<>(Map.of("c1", "The demo works.", "c2", "Explain the setup."));
    private final List<Runnable> waiting = new ArrayList<>();
    private final List<String> asked = new ArrayList<>();
    private final List<String> noted = new ArrayList<>();
    private long size = 10;
    private AiHelpers.Digest answer = new AiHelpers.Digest(List.of(new AiHelpers.Sentence("The demo works.", "c1")), 1);

    private final DigestService.Source source = new DigestService.Source() {
        @Override
        public long recordSize() {
            return size;
        }

        @Override
        public Map<String, String> comments(String roundId, String teamId) {
            if (roundId.equals("R9")) {
                throw new IllegalArgumentException("unknown round R9");
            }
            return teamId.equals("team-b") ? Map.of() : comments;
        }

        @Override
        public void note(String roundId, String teamId, List<Map<String, String>> sentences, long basedOnRecords) {
            noted.add(roundId + " " + teamId + " " + sentences.size() + " " + basedOnRecords);
        }
    };

    private DigestService service(DigestService.Drafter drafter) {
        return new DigestService(source, (requestId, teamId, words) -> {
            asked.add(requestId);
            return drafter.digest(requestId, teamId, words);
        }, waiting::add);
    }

    @Test
    void theCommandAnswersWorkingAndTheSameCommandLaterGetsTheDraftWithItsSources() {
        DigestService digests = service((id, team, words) -> answer);
        assertEquals(DigestService.working("team-a"), digests.draft("R1", "team-a"), "a remote call must not wait for the model");
        assertEquals(DigestService.working("team-a"), digests.draft("R1", "team-a"));
        assertEquals(1, waiting.size(), "a repeat starts no second draft");
        waiting.remove(0).run();
        CommandResult draft = digests.draft("R1", "team-a");
        assertTrue(draft.ok(), draft.message());
        assertEquals("The demo works. [c1]", draft.data().get("sentence-1"));
        assertEquals("The demo works.", draft.data().get("comment-c1"), "the organizer can check each sentence against its source");
        assertEquals("1", draft.data().get("dropped"));
        assertEquals("AI draft, to be checked by a person", draft.data().get("label"));
        assertEquals(DigestBook.fingerprint("R1", "team-a", List.of(Map.of("text", "The demo works.", "source", "c1"))),
                draft.data().get("digestHash"));
        assertEquals(List.of("R1 team-a 1 10"), noted);
        assertEquals(1, asked.size(), "the finished draft is given again, not paid again");
    }

    @Test
    void aNewEvaluationMakesANewDraft() {
        DigestService digests = service((id, team, words) -> answer);
        digests.draft("R1", "team-a");
        waiting.remove(0).run();
        size = 11;
        assertEquals(DigestService.working("team-a"), digests.draft("R1", "team-a"));
        waiting.remove(0).run();
        assertEquals(2, asked.size());
        assertFalse(asked.get(0).equals(asked.get(1)), "another record size is another paid request");
    }

    @Test
    void refusalsAreSaidPlainlyAndNothingIsAskedOfTheModel() {
        DigestService digests = service((id, team, words) -> answer);
        assertEquals("unknown round R9", digests.draft("R9", "team-a").message());
        assertEquals("team team-b has no comment in round R1", digests.draft("R1", "team-b").message());
        assertEquals("the AI helper is not set up on this server", DigestService.off().draft("R1", "team-a").message());
        assertEquals(0, waiting.size());
    }

    @Test
    void aCapOrAnUnreadableAnswerTellsTheOrganizerToWriteByHand() {
        DigestService capped = service((id, team, words) -> {
            throw new BudgetExceeded("the total AI budget is 30 dollars");
        });
        capped.draft("R1", "team-a");
        waiting.remove(0).run();
        assertEquals("the AI helper is off for now (a spending cap is reached); write the digest by hand",
                capped.draft("R1", "team-a").message());
        DigestService broken = service((id, team, words) -> {
            throw new IllegalStateException("not JSON");
        });
        broken.draft("R1", "team-a");
        waiting.remove(0).run();
        assertEquals("the AI draft could not be read; write the digest by hand", broken.draft("R1", "team-a").message());
        assertEquals(List.of(), noted, "a failed draft is never noted, so it cannot be approved");
    }

    @Test
    void whileAnotherDraftRunsTheCommandIsRefusedAndCanBeSentAgain() {
        DigestService busy = new DigestService(source, (id, team, words) -> answer, task -> {
            throw new RejectedExecutionException();
        });
        assertEquals("another digest is being drafted; try again when it is done", busy.draft("R1", "team-a").message());
        assertEquals("another digest is being drafted; try again when it is done", busy.draft("R1", "team-a").message());
    }
}
