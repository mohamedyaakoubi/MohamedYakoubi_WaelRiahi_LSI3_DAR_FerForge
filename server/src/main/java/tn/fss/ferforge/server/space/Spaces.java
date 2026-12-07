package tn.fss.ferforge.server.space;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.security.KeyPair;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.function.BiConsumer;
import tn.fss.ferforge.common.space.SpaceIds;
import tn.fss.ferforge.messaging.PresenceEvent;
import tn.fss.ferforge.messaging.RankingEvent;
import tn.fss.ferforge.messaging.Topics;
import tn.fss.ferforge.server.ServerConfig;
import tn.fss.ferforge.server.ai.AiHelpers;
import tn.fss.ferforge.server.anchor.AnchorWorker;
import tn.fss.ferforge.server.anchor.HederaAnchorSender;
import tn.fss.ferforge.server.core.Clock;
import tn.fss.ferforge.server.core.Engine;
import tn.fss.ferforge.server.core.SpaceRegistry;
import tn.fss.ferforge.server.fairness.FairnessService;
import tn.fss.ferforge.server.offsite.OffsiteConfig;
import tn.fss.ferforge.server.offsite.OffsiteCopy;
import tn.fss.ferforge.server.presence.PresenceListener;

/**
 * Every space (tenant) of the server. The main space's record lives in the data folder itself, as
 * before spaces existed, and its {@code space-created} entries list the other spaces, each in
 * {@code spaces/<id>/} under the data folder. Calls are routed here: a judge's or an organizer's
 * code finds the space that issued it, and every later call names its space.
 */
public final class Spaces implements SpaceRegistry, AutoCloseable {

    private final Path root;
    private final ServerConfig config;
    private final Clock clock;
    private final KeyPair serverKeys;
    private final BiConsumer<String, String> publish; // topic, JSON text
    private final AiHelpers helpers; // null when the AI is off
    private final Executor aiWorkers;
    private final String baseEvent;
    private final Map<String, Space> open = new ConcurrentHashMap<>();

    private Spaces(ServerConfig config, Clock clock, KeyPair serverKeys, BiConsumer<String, String> publish, AiHelpers helpers,
                   Executor aiWorkers) {
        this.root = config.dataDir();
        this.config = config;
        this.clock = clock;
        this.serverKeys = serverKeys;
        this.publish = publish;
        this.helpers = helpers;
        this.aiWorkers = aiWorkers;
        this.baseEvent = String.valueOf(root.toAbsolutePath().normalize().getFileName());
    }

    /** Opens the main space and, from its record, every other space. */
    public static Spaces open(ServerConfig config, Clock clock, KeyPair serverKeys, BiConsumer<String, String> publish,
                              AiHelpers helpers, Executor aiWorkers) throws IOException {
        Spaces spaces = new Spaces(config, clock, serverKeys, publish, helpers, aiWorkers);
        Space main = spaces.build(SpaceIds.MAIN, "", config.organizerCodeHash(), spaces.root, spaces);
        spaces.open.put(SpaceIds.MAIN, main);
        return spaces;
    }

    private Space build(String id, String title, String organizerCodeHash, Path dir, SpaceRegistry registry) throws IOException {
        Space space = Space.files(id, title, organizerCodeHash, dir);
        String topic = Topics.ranking(id);
        space.engine = new Engine(space.journal, space.feedback, space.digestBook, clock, serverKeys, organizerCodeHash,
                event -> publish.accept(topic, event.toJson()), registry);
        FairnessService fairness = config.bridge().map(b -> FairnessService.through(b, space.journal, space.engine))
                .orElseGet(FairnessService::off);
        space.services(helpers, aiWorkers, fairness);
        String event = SpaceIds.eventName(baseEvent, id);
        // the off-site copy and the anchors run after the receipts, on their own threads (N3, F11)
        // only encrypted: without a key the copy stays off rather than send the comments in plain text
        space.offsite = config.offsite().filter(OffsiteConfig::hasKey).map(o -> OffsiteCopy.start(space.journal, space.feedback,
                o.forEvent(SpaceIds.eventName(o.event(), id)).encryptedStore())).orElse(null);
        if (config.offsite().isPresent() && !config.offsite().get().hasKey()) {
            System.out.println("Off-site copy: off for space " + id + ": FERFORGE_OFFSITE_KEY is not set, and the copy is never sent in plain text");
        }
        space.anchors = config.anchor().map(a -> AnchorWorker.start(space.journal, SpaceIds.eventName(a.event(), id),
                HederaAnchorSender.testnet(a.operatorId(), a.operatorKey(), a.topic(), a.submitKey()))).orElse(null);
        if (space.engine.roundView().roundId().isEmpty()) {
            // the topic exists from the start, so a screen can subscribe before the first round (ADR 0013)
            publish.accept(topic, new RankingEvent(0, "", 0, List.of()).toJson());
        } else {
            space.engine.publishCurrentRanking();
        }
        System.out.printf("space %s open: record has %d entries, event name %s%n", id, space.journal.size(), event);
        return space;
    }

    // ------------------------------------------------------------------ SpaceRegistry (the main record)

    @Override
    public Map<String, String> titles() {
        Map<String, String> titles = new TreeMap<>();
        open.forEach((id, space) -> {
            if (!SpaceIds.MAIN.equals(id)) {
                titles.put(id, space.title);
            }
        });
        return titles;
    }

    @Override
    public boolean exists(String spaceId) {
        return open.containsKey(spaceId);
    }

    @Override
    public void open(String spaceId, String title, String organizerCodeHash) {
        if (!SpaceIds.valid(spaceId) || SpaceIds.MAIN.equals(spaceId) || open.containsKey(spaceId)) {
            throw new IllegalStateException("space " + spaceId + " cannot be opened twice");
        }
        try {
            open.put(spaceId, build(spaceId, title, organizerCodeHash, root.resolve("spaces").resolve(spaceId), null));
        } catch (IOException e) {
            throw new UncheckedIOException("the space " + spaceId + " could not be opened", e);
        }
    }

    // ------------------------------------------------------------------ routing

    public Space main() {
        return open.get(SpaceIds.MAIN);
    }

    /** The space with this id; an empty or null id is the main space. */
    public Optional<Space> get(String spaceId) {
        return Optional.ofNullable(open.get(SpaceIds.orMain(spaceId)));
    }

    /** The space that issued this judge code; the main space when none did, so the refusal and its counting happen there. */
    public Space forJudgeCode(String code) {
        for (Space space : open.values()) {
            if (space.engine.issuedCode(code)) {
                return space;
            }
        }
        return main();
    }

    /** The space whose organizer code this is; the main space when none, which refuses it. */
    public Space forOrganizerCode(String code) {
        for (Space space : open.values()) {
            if (!SpaceIds.MAIN.equals(space.id) && space.engine.isOrganizerCode(code)) {
                return space;
            }
        }
        return main();
    }

    /** A judge's enrollment key, for heartbeats: {@code who} is "space/judge" ({@link PresenceListener#who}). */
    public Optional<String> keyOf(String who) {
        int slash = who.indexOf('/');
        if (slash < 0) {
            return Optional.empty();
        }
        return get(who.substring(0, slash)).flatMap(space -> space.engine.publicKeyOf(who.substring(slash + 1)));
    }

    /** Every enrolled judge of every space, as "space/judge". */
    public Set<String> judges() {
        Set<String> all = new java.util.HashSet<>();
        open.forEach((id, space) -> space.engine.judgeIds().forEach(judge -> all.add(PresenceListener.who(id, judge))));
        return all;
    }

    /**
     * Splits the server's presence picture by space and keeps each part for that space's organizer,
     * who asks for it with the signed presence command. It goes on no topic: on the broker, anyone on
     * the private network could read it (threat model T117).
     */
    public void publishPresence(PresenceEvent all) {
        Map<String, List<PresenceEvent.Judge>> bySpace = new HashMap<>();
        open.keySet().forEach(id -> bySpace.put(id, new ArrayList<>()));
        for (PresenceEvent.Judge judge : all.judges()) {
            int slash = judge.judgeId().indexOf('/');
            List<PresenceEvent.Judge> list = slash < 0 ? null : bySpace.get(judge.judgeId().substring(0, slash));
            if (list != null) {
                list.add(new PresenceEvent.Judge(judge.judgeId().substring(slash + 1), judge.online(), judge.secondsSinceLastSeen()));
            }
        }
        bySpace.forEach((id, judges) -> open.get(id).presence =
                new PresenceEvent(judges, SpaceIds.MAIN.equals(id) ? all.dropped() : new LinkedHashMap<>()).toJson());
    }

    /** The remote services' view: every call finds its space here. */
    public tn.fss.ferforge.server.rmi.Routes routes() {
        return new tn.fss.ferforge.server.rmi.Routes() {
            @Override
            public Optional<Target> space(String spaceId) {
                return get(spaceId).map(Space::target);
            }

            @Override
            public Target forJudgeCode(String code) {
                return Spaces.this.forJudgeCode(code).target();
            }

            @Override
            public Target forOrganizerCode(String code) {
                return Spaces.this.forOrganizerCode(code).target();
            }
        };
    }

    public int size() {
        return open.size();
    }

    @Override
    public void close() throws IOException {
        for (Space space : open.values()) {
            space.close();
        }
    }
}
