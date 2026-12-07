package tn.fss.ferforge.projector;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/** The room PC's last server address and space, so the projector opens on them next time. No secret is kept. */
final class ProjectorSettings {

    private static final Path FILE = Path.of(System.getProperty("user.home"), ".ferforge", "projector.properties");

    private ProjectorSettings() {}

    static Properties load() {
        Properties p = new Properties();
        if (Files.isRegularFile(FILE)) {
            try (InputStream in = Files.newInputStream(FILE)) {
                p.load(in);
            } catch (IOException e) {
                // an unreadable file only means the room PC types the address again
            }
        }
        return p;
    }

    static void save(String server, String space) {
        Properties p = new Properties();
        p.setProperty("server", server);
        p.setProperty("space", space);
        try {
            Files.createDirectories(FILE.getParent());
            try (OutputStream out = Files.newOutputStream(FILE)) {
                p.store(out, "Fer forge projector");
            }
        } catch (IOException e) {
            // not saved: the room PC types it again next time
        }
    }
}
