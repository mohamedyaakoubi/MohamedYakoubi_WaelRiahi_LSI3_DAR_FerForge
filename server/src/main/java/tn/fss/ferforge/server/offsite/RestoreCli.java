package tn.fss.ferforge.server.offsite;

import java.nio.file.Path;

/**
 * Restores an event's files from the off-site copy into an empty folder (design N7):
 * {@code java -cp ferforge-server.jar tn.fss.ferforge.server.offsite.RestoreCli FOLDER}, with
 * {@code FERFORGE_OFFSITE_URL}, {@code FERFORGE_OFFSITE_EVENT} and the copy's key {@code FERFORGE_OFFSITE_KEY} set. Prints what was restored, never
 * the address or the password. Exit code 0 when restored, 1 when the copy does not verify or the
 * folder is not empty, 2 when the copy cannot be read.
 */
public final class RestoreCli {

    private RestoreCli() {}

    public static void main(String[] args) {
        String url = System.getenv("FERFORGE_OFFSITE_URL");
        String event = System.getenv("FERFORGE_OFFSITE_EVENT");
        String key = System.getenv("FERFORGE_OFFSITE_KEY");
        if (args.length != 1 || url == null || event == null || key == null) {
            System.err.println("usage: FERFORGE_OFFSITE_URL=... FERFORGE_OFFSITE_EVENT=... FERFORGE_OFFSITE_KEY=... java -cp "
                    + "ferforge-server.jar tn.fss.ferforge.server.offsite.RestoreCli EMPTY-FOLDER");
            System.exit(2);
        }
        try {
            OffsiteStore store = OffsiteConfig.parse(url, event).withKey(key).encryptedStore(); // lines decrypt here
            Restore.Result result = Restore.into(Path.of(args[0]), store.recordLines(), store.commentLines());
            System.out.println(result.describe());
            System.exit(0);
        } catch (IllegalStateException | IllegalArgumentException e) {
            System.err.println("not restored: " + e.getMessage());
            System.exit(1);
        } catch (Exception e) {
            System.err.println("the copy cannot be read (" + e.getClass().getSimpleName() + ")");
            System.exit(2);
        }
    }
}
