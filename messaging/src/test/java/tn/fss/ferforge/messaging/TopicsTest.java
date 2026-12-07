package tn.fss.ferforge.messaging;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** Each space has its own pair of topics; the main space keeps the names it had before spaces. */
class TopicsTest {

    @Test
    void theMainSpaceKeepsItsNames() {
        assertEquals("ferforge.ranking", Topics.ranking("main"));
        assertEquals("ferforge.presence", Topics.presence("main"));
        assertEquals("ferforge.ranking", Topics.ranking(null), "no space means the main space");
        assertEquals("ferforge.presence", Topics.presence(""));
    }

    @Test
    void anotherSpaceHasItsOwnTopics() {
        assertEquals("ferforge.ranking.dar-class", Topics.ranking("dar-class"));
        assertEquals("ferforge.presence.dar-class", Topics.presence("dar-class"));
    }
}
