package tn.fss.ferforge.organizer;

import java.util.Hashtable;
import java.util.Map;
import javax.naming.Context;
import javax.naming.InitialContext;
import tn.fss.ferforge.common.crypto.ClientIdentity;
import tn.fss.ferforge.common.dto.CommandResult;
import tn.fss.ferforge.common.dto.EnrollResult;
import tn.fss.ferforge.common.rmi.OrganizerService;
import tn.fss.ferforge.common.score.CommandPayload;

/**
 * Talks to the organizer's remote service (design F1, threat model T15, T24): binds the organizer's
 * key once with the bootstrap code, then signs every command. Command numbers must grow; the last
 * one is kept next to the key, and the clock in milliseconds is a floor, so a lost key file never
 * reuses an old number. One command at a time per key: the server refuses a number that arrives
 * after a higher one, and the key file is rewritten for each number.
 */
public final class OrganizerClient {

    private final OrganizerService service;
    private final ClientIdentity identity;

    OrganizerClient(OrganizerService service, ClientIdentity identity) {
        this.service = service;
        this.identity = identity;
    }

    /** A client over a service already looked up (or a stand-in, in tests). */
    public static OrganizerClient over(OrganizerService service, ClientIdentity identity) {
        return new OrganizerClient(service, identity);
    }

    /** Looks the service up through JNDI over the RMI registry, as in the course's TP5. */
    public static OrganizerClient connect(String host, int registryPort, ClientIdentity identity) throws Exception {
        Hashtable<String, String> env = new Hashtable<>();
        env.put(Context.INITIAL_CONTEXT_FACTORY, "com.sun.jndi.rmi.registry.RegistryContextFactory");
        env.put(Context.PROVIDER_URL, "rmi://" + host + ":" + registryPort);
        Context context = new InitialContext(env);
        try {
            return new OrganizerClient((OrganizerService) context.lookup(OrganizerService.JNDI_NAME), identity);
        } finally {
            context.close();
        }
    }

    public EnrollResult enroll(String bootstrapCode) throws Exception {
        EnrollResult result = service.enrollOrganizer(bootstrapCode, identity.publicKeyBase64());
        if (result.accepted()) {
            identity.rememberSpace(result.spaceId()); // the code opened this space; every command names it
        }
        return result;
    }

    /** The space this organizer runs: "main" for the server owner. */
    public String spaceId() {
        return identity.spaceId();
    }

    public CommandResult command(String name, Map<String, Object> args) throws Exception {
        synchronized (identity) { // numbered and sent in the same order, whatever the threads
            long seq = nextSeq(identity.value("lastSeq").map(Long::parseLong).orElse(0L), System.currentTimeMillis());
            identity.remember("lastSeq", String.valueOf(seq)); // kept before sending: a number is never sent twice
            return service.run(identity.spaceId(), CommandPayload.sign(identity.privateKey(), name, args, seq));
        }
    }

    /** The next command number: above the last one used, and never below the clock. */
    static long nextSeq(long last, long nowMillis) {
        return Math.max(last + 1, nowMillis);
    }
}
