package tn.fss.ferforge.server;

import java.util.Optional;
import tn.fss.ferforge.server.offsite.OffsiteConfig;

import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.util.Map;
import tn.fss.ferforge.server.core.Codes;

/**
 * Server settings, read from environment variables so the same image runs on a laptop and on the
 * cloud machine. The event itself (teams, grid, rounds, judges' codes) is created by the organizer
 * through signed commands, not here. The organizer's one-time bootstrap code is a secret: only its
 * fingerprint is kept, and it is never logged. The off-site copy is on only when
 * {@code FERFORGE_OFFSITE_URL} is set; its event name is {@code FERFORGE_OFFSITE_EVENT}, or the data
 * folder's name.
 */
public record ServerConfig(Path dataDir, int registryPort, int objectPort, String brokerBind, String presenceBind,
                           String organizerCodeHash, Optional<OffsiteConfig> offsite) {

    public static ServerConfig fromEnvironment(Map<String, String> env) {
        String code = env.getOrDefault("FERFORGE_ORGANIZER_CODE", "");
        if (code.replace("-", "").strip().length() < Codes.LENGTH) {
            throw new IllegalArgumentException("set FERFORGE_ORGANIZER_CODE to a code of at least "
                    + Codes.LENGTH + " letters (the organizer tool makes one)");
        }
        Path dataDir = Path.of(env.getOrDefault("FERFORGE_DATA", "data"));
        String offsiteUrl = env.getOrDefault("FERFORGE_OFFSITE_URL", "").strip();
        Optional<OffsiteConfig> offsite = offsiteUrl.isEmpty() ? Optional.empty()
                : Optional.of(OffsiteConfig.parse(offsiteUrl, env.getOrDefault("FERFORGE_OFFSITE_EVENT",
                        String.valueOf(dataDir.toAbsolutePath().normalize().getFileName()))));
        ServerConfig config = new ServerConfig(
                dataDir,
                Integer.parseInt(env.getOrDefault("FERFORGE_RMI_PORT", "1099")),
                Integer.parseInt(env.getOrDefault("FERFORGE_OBJECT_PORT", "1100")),
                env.getOrDefault("FERFORGE_BROKER_BIND", "tcp://0.0.0.0:61616"),
                env.getOrDefault("FERFORGE_PRESENCE_BIND", "0.0.0.0:9876"),
                Codes.hash(code),
                offsite);
        config.presenceAddress(); // a wrong address stops the start here, not later
        return config;
    }

    /** The UDP address of the presence port, from "host:port". */
    public InetSocketAddress presenceAddress() {
        int colon = presenceBind.lastIndexOf(':');
        if (colon <= 0 || colon == presenceBind.length() - 1) {
            throw new IllegalArgumentException("FERFORGE_PRESENCE_BIND must look like 0.0.0.0:9876");
        }
        return new InetSocketAddress(presenceBind.substring(0, colon), Integer.parseInt(presenceBind.substring(colon + 1)));
    }
}
