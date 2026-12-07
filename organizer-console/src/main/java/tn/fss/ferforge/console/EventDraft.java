package tn.fss.ferforge.console;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import tn.fss.ferforge.common.grid.Grids;
import tn.fss.ferforge.common.json.CanonicalJson;

/**
 * What the organizer types in the console's forms, turned into the arguments of the server's
 * commands (design F1, F2, F21): an event from a title, a pasted list of team names and a grid
 * picked from a list; reviewers from a pasted list of "id, own team" lines. The server checks
 * everything again; this class gives a clear message before anything is sent, and makes the ids
 * the server accepts (letters, digits and dashes, at most 32). Plain logic, tested without a screen.
 */
final class EventDraft {

    /** A grid the console offers, shipped inside the console. */
    record GridChoice(String label, String resource) {
        @Override
        public String toString() {
            return label;
        }
    }

    /** One reviewer or judge: the id the server knows, and the team they belong to (empty for a jury). */
    record Reviewer(String id, String ownTeam) {}

    static final List<GridChoice> GRIDS = List.of(
            new GridChoice("Course peer review (DAR grid of the teacher)", "peer-review-dar-2026.json"),
            new GridChoice("Hackathon jury", "hackathon-jury.json"));

    static final int MAX_TEAMS = 200;
    private static final int MAX_ID = 32;

    private EventDraft() {}

    /** A shipped grid, checked as the server will check it. */
    static Map<String, Object> grid(GridChoice choice) throws IOException {
        try (InputStream in = EventDraft.class.getResourceAsStream("grids/" + choice.resource())) {
            if (in == null) {
                throw new IOException("the grid " + choice.resource() + " is missing from the console");
            }
            Map<String, Object> grid = CanonicalJson.read(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            Grids.fromMap(grid);
            return grid;
        }
    }

    /** A space id from its title: like an event id, at most 20 characters, never "main". */
    static String spaceId(String title) {
        String id = id(title);
        if (id.length() > 20) {
            id = id.substring(0, 20).replaceAll("-+$", "");
        }
        if (id.isEmpty() || tn.fss.ferforge.common.space.SpaceIds.MAIN.equals(id)) {
            throw new IllegalArgumentException("type a title with letters or digits, other than main");
        }
        return id;
    }

    /** The text file the server owner gives a new organizer: what the code is for and what to do with it. */
    static String organizerSheet(String spaceId, String title, String code, String server) {
        String n = "\n";
        return "Fer forge: your organizer space" + n + n
                + "Space: " + title + " (" + spaceId + ")" + n
                + "Server address: " + server + n
                + "Organizer code (works once): " + code + n + n
                + "1. Join the server's private network: open the Tailscale share link the server owner sent you," + n
                + "   sign in with any Tailscale account and accept. Your judges and your room screen do the same." + n
                + "2. Start the organizer console, type the server address and press Connect." + n
                + "3. Paste the organizer code in the Bootstrap code field and press Enroll." + n
                + "   Your console then runs this space only: your events, codes, judges and results." + n
                + "4. Keep the .ferforge folder in your user folder: it holds your organizer key." + n + n
                + "Students in a peer review need no app and no Tailscale: they use the public page with the codes you issue." + n;
    }

    /** An id the server accepts: accents removed, spaces and signs turned into dashes, lower case. */
    static String id(String text) {
        String plain = Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        String id = plain.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("(^-+|-+$)", "");
        if (id.length() > MAX_ID) {
            id = id.substring(0, MAX_ID).replaceAll("-+$", "");
        }
        return id;
    }

    /** One team name per line; empty lines are skipped, a name may not appear twice. */
    static List<String> teamNames(String pasted) {
        List<String> names = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String line : pasted.split("\\R")) {
            String name = line.strip();
            if (name.isEmpty()) {
                continue;
            }
            if (name.length() > 80) {
                throw new IllegalArgumentException("a team name is longer than 80 characters: " + name.substring(0, 40) + "...");
            }
            if (!seen.add(name.toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException("the team " + name + " is in the list twice");
            }
            names.add(name);
        }
        if (names.isEmpty()) {
            throw new IllegalArgumentException("type the teams, one per line");
        }
        if (names.size() > MAX_TEAMS) {
            throw new IllegalArgumentException("at most " + MAX_TEAMS + " teams");
        }
        return names;
    }

    /** The arguments of "create-event": teams numbered team-01, team-02... in the order typed, all on time. */
    static Map<String, Object> createEvent(String title, String pastedTeams, Map<String, Object> grid) {
        String cleanTitle = title.strip();
        if (cleanTitle.isEmpty() || cleanTitle.length() > 120) {
            throw new IllegalArgumentException("type the event's title (at most 120 characters)");
        }
        String eventId = id(cleanTitle);
        if (eventId.isEmpty()) {
            eventId = "event";
        }
        List<String> names = teamNames(pastedTeams);
        List<Map<String, Object>> teams = new ArrayList<>();
        for (int i = 0; i < names.size(); i++) {
            teams.add(Map.of("id", String.format(Locale.ROOT, "team-%02d", i + 1), "name", names.get(i), "onTime", true));
        }
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("eventId", eventId);
        args.put("title", cleanTitle);
        args.put("teams", teams);
        args.put("grid", grid);
        return args;
    }

    /**
     * One reviewer per line, "id, own team" or just "id" for a jury. The team may be given by its
     * name or its id; the id is made into one the server accepts.
     */
    static List<Reviewer> reviewers(String pasted, Map<String, String> teamsById) {
        Map<String, String> idByName = new LinkedHashMap<>();
        teamsById.forEach((id, name) -> idByName.put(name.strip().toLowerCase(Locale.ROOT), id));
        List<Reviewer> reviewers = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        int lineNumber = 0;
        for (String line : pasted.split("\\R")) {
            lineNumber++;
            if (line.isBlank()) {
                continue;
            }
            String[] parts = line.split(",", 2);
            String id = id(parts[0]);
            if (id.isEmpty()) {
                throw new IllegalArgumentException("line " + lineNumber + ": no reviewer id before the comma");
            }
            if (!seen.add(id)) {
                throw new IllegalArgumentException("line " + lineNumber + ": the reviewer " + id + " is in the list twice");
            }
            String team = "";
            if (parts.length == 2 && !parts[1].isBlank()) {
                String typed = parts[1].strip();
                team = teamsById.containsKey(typed) ? typed : idByName.getOrDefault(typed.toLowerCase(Locale.ROOT), null);
                if (team == null) {
                    throw new IllegalArgumentException("line " + lineNumber + ": no team named " + typed);
                }
            }
            reviewers.add(new Reviewer(id, team));
        }
        if (reviewers.isEmpty()) {
            throw new IllegalArgumentException("type the reviewers, one per line: id, own team");
        }
        if (reviewers.size() > MAX_TEAMS) {
            throw new IllegalArgumentException("at most 200 codes at once");
        }
        return reviewers;
    }

    /** Lines for the reviewer list: {@code perTeam} reviewers from each team, numbered after the team. */
    static String reviewerLines(Map<String, String> teamsById, int perTeam) {
        if (perTeam < 1 || perTeam > 20) {
            throw new IllegalArgumentException("reviewers per team: from 1 to 20");
        }
        StringBuilder lines = new StringBuilder();
        teamsById.forEach((id, name) -> {
            for (int i = 1; i <= perTeam; i++) {
                lines.append(id).append("-r").append(i).append(", ").append(name).append('\n');
            }
        });
        return lines.toString();
    }

    /** The arguments of "issue-codes". */
    static Map<String, Object> issueCodes(List<Reviewer> reviewers, int validityHours) {
        if (validityHours < 1 || validityHours > 720) {
            throw new IllegalArgumentException("codes stay valid from 1 to 720 hours");
        }
        List<Map<String, Object>> judges = new ArrayList<>();
        for (Reviewer r : reviewers) {
            judges.add(r.ownTeam().isEmpty() ? Map.of("judgeId", r.id()) : Map.of("judgeId", r.id(), "ownTeam", r.ownTeam()));
        }
        return Map.of("judges", judges, "validityHours", validityHours);
    }

    /** A duration typed as a number and a unit, in seconds. */
    static int seconds(String number, String unit) {
        long n;
        try {
            n = Long.parseLong(number.strip());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("type the length as a whole number");
        }
        long factor = switch (unit) {
            case "days" -> 86_400;
            case "hours" -> 3_600;
            default -> 60;
        };
        if (n < 1 || n * factor > 30L * 86_400) {
            throw new IllegalArgumentException("a round lasts at most 30 days");
        }
        return (int) (n * factor);
    }
}
