package tn.fss.ferforge.server;

import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import tn.fss.ferforge.server.ai.AiSettings;
import tn.fss.ferforge.server.anchor.AnchorSettings;
import tn.fss.ferforge.server.core.Codes;
import tn.fss.ferforge.server.offsite.OffsiteConfig;

/**
 * Server settings, read from environment variables so the same image runs on a laptop and on the
 * cloud machine. The event itself (teams, grid, rounds, judges' codes) is created by the organizer
 * through signed commands, not here. The organizer's one-time bootstrap code is a secret: only its
 * fingerprint is kept, and it is never logged. The off-site copy is on only when
 * {@code FERFORGE_OFFSITE_URL} is set; its event name is {@code FERFORGE_OFFSITE_EVENT}, or the data
 * folder's name. The fairness analysis is on only when {@code FERFORGE_BRIDGE} names the CORBA bridge.
 */
public record ServerConfig(Path dataDir, int registryPort, int objectPort, String brokerBind, String presenceBind,
                           String organizerCodeHash, Optional<OffsiteConfig> offsite, Optional<AnchorSettings> anchor,
                           Optional<AiSettings> ai,
                           Optional<InetSocketAddress> bridge) {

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
        String offsiteKey = env.getOrDefault("FERFORGE_OFFSITE_KEY", "").strip();
        if (offsite.isPresent() && !offsiteKey.isEmpty()) {
            offsite = Optional.of(offsite.get().withKey(offsiteKey)); // the copy is encrypted before it leaves (N3)
        }
        String event = String.valueOf(dataDir.toAbsolutePath().normalize().getFileName());
        Optional<AnchorSettings> anchor = anchorSettings(env, event);
        ServerConfig config = new ServerConfig(
                dataDir,
                Integer.parseInt(env.getOrDefault("FERFORGE_RMI_PORT", "1099")),
                Integer.parseInt(env.getOrDefault("FERFORGE_OBJECT_PORT", "1100")),
                env.getOrDefault("FERFORGE_BROKER_BIND", "tcp://0.0.0.0:61616"),
                env.getOrDefault("FERFORGE_PRESENCE_BIND", "0.0.0.0:9876"),
                Codes.hash(code),
                offsite,
                anchor,
                AiSettings.fromEnvironment(env),
                Optional.of(env.getOrDefault("FERFORGE_BRIDGE", "").strip()).filter(b -> !b.isEmpty())
                        .map(b -> address(b, "FERFORGE_BRIDGE must look like bridge:7070")));
        config.presenceAddress(); // a wrong address stops the start here, not later
        return config;
    }

    /** Anchoring is on only when all four Hedera settings are given; some but not all is a mistake that stops the start. */
    private static Optional<AnchorSettings> anchorSettings(Map<String, String> env, String event) {
        String[] names = {"FERFORGE_HEDERA_OPERATOR_ID", "FERFORGE_HEDERA_OPERATOR_KEY", "FERFORGE_HEDERA_TOPIC", "FERFORGE_HEDERA_SUBMIT_KEY"};
        String[] values = new String[names.length];
        int given = 0;
        for (int i = 0; i < names.length; i++) {
            values[i] = env.getOrDefault(names[i], "").strip();
            given += values[i].isEmpty() ? 0 : 1;
        }
        if (given == 0) {
            return Optional.empty();
        }
        if (given < names.length) {
            throw new IllegalArgumentException("anchoring needs all of " + String.join(", ", names));
        }
        return Optional.of(new AnchorSettings(values[0], values[1], values[2], values[3], event));
    }

    /** The UDP address of the presence port, from "host:port". */
    public InetSocketAddress presenceAddress() {
        InetSocketAddress address = address(presenceBind, "FERFORGE_PRESENCE_BIND must look like 0.0.0.0:9876");
        return new InetSocketAddress(address.getHostString(), address.getPort());
    }

    /** "host:port", with the host's name not looked up yet. */
    private static InetSocketAddress address(String text, String problem) {
        int colon = text.lastIndexOf(':');
        if (colon <= 0 || colon == text.length() - 1) {
            throw new IllegalArgumentException(problem);
        }
        return InetSocketAddress.createUnresolved(text.substring(0, colon), Integer.parseInt(text.substring(colon + 1)));
    }
}
