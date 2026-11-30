package tn.fss.ferforge.organizer;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import tn.fss.ferforge.common.security.OwnerOnlyFiles;

/**
 * The judges' one-time codes file (threat model T16): one line per judge with its id, its own team
 * and its code, readable by its owner only. A later issue adds its lines instead of replacing the
 * file: the server keeps only fingerprints, so a code lost from this file before it was handed out
 * could never be shown again. Used by the command-line tool and the console.
 */
public final class CodesFile {

    private CodesFile() {}

    /** Adds one line per issued code; {@code ownTeams} gives each judge's own team, or nothing. */
    public static void write(Path file, Map<String, String> ownTeams, Map<String, String> codes) throws IOException {
        String before = Files.exists(file) ? Files.readString(file, StandardCharsets.UTF_8) : "";
        StringBuilder text = new StringBuilder(before.isBlank() ? "judgeId,ownTeam,code\n" : before);
        if (text.charAt(text.length() - 1) != '\n') {
            text.append('\n');
        }
        for (Map.Entry<String, String> code : codes.entrySet()) {
            text.append(code.getKey()).append(',').append(ownTeams.getOrDefault(code.getKey(), "")).append(',')
                    .append(code.getValue()).append('\n');
        }
        OwnerOnlyFiles.write(file, text.toString().getBytes(StandardCharsets.UTF_8));
    }
}
