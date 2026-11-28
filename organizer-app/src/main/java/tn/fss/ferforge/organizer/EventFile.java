package tn.fss.ferforge.organizer;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import tn.fss.ferforge.common.grid.Grids;
import tn.fss.ferforge.common.json.CanonicalJson;

/**
 * Reads an event file for {@code create-event}: an event id, a title, the teams, and the grid,
 * given either as an object or as the path of a grid file next to the event file. The grid is
 * checked here too, so a broken grid is reported before anything is sent.
 *
 * <pre>
 * {"eventId": "dar-2026", "title": "DAR peer review",
 *  "teams": [{"id": "team-01", "name": "Distributed chat", "onTime": true}, ...],
 *  "grid": "../grids/peer-review-dar-2026.json"}
 * </pre>
 */
final class EventFile {

    private EventFile() {}

    @SuppressWarnings("unchecked")
    static Map<String, Object> read(Path file) throws IOException {
        Map<String, Object> event = new LinkedHashMap<>(CanonicalJson.read(Files.readString(file, StandardCharsets.UTF_8)));
        Object grid = event.get("grid");
        Map<String, Object> gridMap;
        if (grid instanceof String path) {
            Path gridFile = file.toAbsolutePath().getParent().resolve(path).normalize();
            gridMap = CanonicalJson.read(Files.readString(gridFile, StandardCharsets.UTF_8));
        } else if (grid instanceof Map<?, ?> inline) {
            gridMap = (Map<String, Object>) inline;
        } else {
            throw new IllegalArgumentException("the event file needs a grid: an object or the path of a grid file");
        }
        Grids.fromMap(gridMap); // a broken grid is refused here, with the exact problem
        event.put("grid", gridMap);
        return event;
    }
}
