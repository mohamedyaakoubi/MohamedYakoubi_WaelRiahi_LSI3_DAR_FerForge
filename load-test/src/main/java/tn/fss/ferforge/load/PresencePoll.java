package tn.fss.ferforge.load;

import java.nio.file.Path;
import java.util.Map;
import java.util.function.Consumer;
import tn.fss.ferforge.common.crypto.ClientIdentity;
import tn.fss.ferforge.common.dto.CommandResult;
import tn.fss.ferforge.organizer.OrganizerClient;

/**
 * Asks the server who is here every 2 s with the organizer's signed presence command, as the console
 * does (threat model T117). Off when no organizer profile is given: presence is then not measured.
 */
final class PresencePoll implements AutoCloseable {

    private final Thread thread;

    private PresencePoll(Thread thread) {
        this.thread = thread;
    }

    static PresencePoll start(Map<String, String> env, String host, Consumer<String> onPicture) throws Exception {
        String profile = env.get("FERFORGE_ORGANIZER_PROFILE");
        if (profile == null || profile.isBlank()) {
            System.out.println("presence: not measured (set FERFORGE_ORGANIZER_PROFILE to the organizer's profile)");
            return new PresencePoll(null);
        }
        ClientIdentity identity = ClientIdentity.loadOrCreate(Path.of(System.getProperty("user.home"), ".ferforge",
                profile + ".properties"));
        OrganizerClient organizer = OrganizerClient.connect(host, 1099, identity);
        Thread thread = Thread.ofPlatform().daemon().name("presence-poll").start(() -> {
            while (!Thread.currentThread().isInterrupted()) {
                try {
                    CommandResult result = organizer.command("presence", Map.of());
                    if (result.ok() && result.data().containsKey("presence")) {
                        onPicture.accept(result.data().get("presence"));
                    }
                    Thread.sleep(2_000);
                } catch (InterruptedException e) {
                    return;
                } catch (Exception e) {
                    // the next question, 2 s later, tries again
                }
            }
        });
        return new PresencePoll(thread);
    }

    @Override
    public void close() {
        if (thread != null) {
            thread.interrupt();
        }
    }
}
