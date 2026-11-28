package tn.fss.ferforge.organizer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** F1, F3 and the S2 failure rows: event files point to their grid, and a broken grid stops here. */
class EventFileTest {

    @TempDir
    Path dir;

    private static final String GRID = "{\"id\":\"g\",\"title\":\"Grid\",\"mode\":\"jury\",\"criteria\":[{\"id\":\"overall\","
            + "\"label\":\"Overall\",\"labelFr\":\"Global\",\"maxTenths\":100,\"stepTenths\":5}]}";

    @Test
    void aGridPathIsReadNextToTheEventFile() throws Exception {
        Files.createDirectories(dir.resolve("grids"));
        Files.writeString(dir.resolve("grids").resolve("g.json"), GRID);
        Files.createDirectories(dir.resolve("events"));
        Path event = dir.resolve("events").resolve("e.json");
        Files.writeString(event, "{\"eventId\":\"e1\",\"title\":\"T\",\"teams\":[{\"id\":\"t1\",\"name\":\"Team 1\"}],"
                + "\"grid\":\"../grids/g.json\"}");
        Map<String, Object> read = EventFile.read(event);
        assertEquals("e1", read.get("eventId"));
        assertEquals("g", ((Map<?, ?>) read.get("grid")).get("id"));
    }

    @Test
    void anInlineGridIsKept() throws Exception {
        Path event = dir.resolve("e.json");
        Files.writeString(event, "{\"eventId\":\"e1\",\"title\":\"T\",\"teams\":[],\"grid\":" + GRID + "}");
        assertEquals("g", ((Map<?, ?>) EventFile.read(event).get("grid")).get("id"));
    }

    @Test
    void aMissingOrBrokenGridIsRefusedBeforeAnythingIsSent() throws Exception {
        Path noGrid = dir.resolve("a.json");
        Files.writeString(noGrid, "{\"eventId\":\"e1\",\"title\":\"T\",\"teams\":[]}");
        assertEquals("the event file needs a grid: an object or the path of a grid file",
                assertThrows(IllegalArgumentException.class, () -> EventFile.read(noGrid)).getMessage());
        Path broken = dir.resolve("b.json");
        Files.writeString(broken, "{\"eventId\":\"e1\",\"title\":\"T\",\"teams\":[],\"grid\":" + GRID.replace("\"stepTenths\":5", "\"stepTenths\":3") + "}");
        assertEquals("grid: the step of overall does not divide its maximum",
                assertThrows(IllegalArgumentException.class, () -> EventFile.read(broken)).getMessage());
    }

    @Test
    void theSampleEventsOfTheRepositoryRead() throws Exception {
        for (String name : new String[] {"demo-peer-review.json", "demo-hackathon.json"}) {
            Map<String, Object> event = EventFile.read(Path.of("..", "events", name));
            assertEquals(4, ((java.util.List<?>) event.get("teams")).size(), name);
        }
    }
}
