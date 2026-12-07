package tn.fss.ferforge.common.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import tn.fss.ferforge.common.dto.EnrollResult;

/** Space ids: short, lower case, safe as a folder and a topic name; an empty id is the main space. */
class SpaceIdsTest {

    @Test
    void validIds() {
        assertTrue(SpaceIds.valid("main"));
        assertTrue(SpaceIds.valid("a"));
        assertTrue(SpaceIds.valid("dar-class-2026"));
        assertTrue(SpaceIds.valid("a".repeat(20)));
        assertFalse(SpaceIds.valid("a".repeat(21)));
        assertFalse(SpaceIds.valid("-dar"));
        assertFalse(SpaceIds.valid("dar-"));
        assertFalse(SpaceIds.valid("Dar"));
        assertFalse(SpaceIds.valid("../x"));
        assertFalse(SpaceIds.valid(""));
        assertFalse(SpaceIds.valid(null));
    }

    @Test
    void anEmptyIdIsTheMainSpace() {
        assertEquals("main", SpaceIds.orMain(null));
        assertEquals("main", SpaceIds.orMain(" "));
        assertEquals("dar", SpaceIds.orMain("dar"));
    }

    @Test
    void eventNamesFitFortyCharacters() {
        assertEquals("video-demo", SpaceIds.eventName("video-demo", "main"));
        assertEquals("video-demo-dar", SpaceIds.eventName("video-demo", "dar"));
        String base = "b".repeat(30);
        String name = SpaceIds.eventName(base, "c".repeat(20));
        assertEquals(40, name.length());
        assertTrue(name.endsWith("-" + "c".repeat(20)));
        assertEquals(40, SpaceIds.eventName("b".repeat(19), "c".repeat(20)).length(), "exactly 40 is kept whole");
    }

    @Test
    void anEnrollmentNamesItsSpaceAndDefaultsToMain() {
        assertEquals("main", new EnrollResult(true, "j", "").spaceId());
        assertEquals("main", new EnrollResult(true, "j", "", null).spaceId());
        EnrollResult moved = new EnrollResult(true, "j", "").inSpace("dar");
        assertEquals("dar", moved.spaceId());
        assertEquals("j", moved.judgeId());
        assertTrue(moved.accepted());
    }
}
