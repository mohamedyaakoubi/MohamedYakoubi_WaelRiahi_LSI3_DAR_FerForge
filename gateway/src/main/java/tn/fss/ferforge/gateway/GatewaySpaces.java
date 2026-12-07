package tn.fss.ferforge.gateway;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Supplier;
import tn.fss.ferforge.common.space.SpaceIds;

/**
 * The spaces (tenants) the public page can show. Each has its own record view, ranking feed, live
 * hub and anchor status. The main space is open from the start; another opens the first time a page
 * asks for it, and only if its folder holds a record, so a typed name never makes the gateway hold
 * anything (threat model T65). At most {@link #MAX_SPACES} are kept.
 */
final class GatewaySpaces {

    /** One space as the gateway serves it. */
    record Space(String id, RankingFeed feed, RecordView record, Supplier<Map<String, Object>> anchors, LiveHub hub) {}

    static final int MAX_SPACES = 500;

    private final Map<String, Space> open = new ConcurrentHashMap<>();
    private final Optional<Path> spacesDir;
    private final Function<String, Space> opener;

    /** {@code opener} builds a space from its id; its files are in {@code spacesDir/<id>/}. */
    GatewaySpaces(Space main, Optional<Path> spacesDir, Function<String, Space> opener) {
        open.put(SpaceIds.MAIN, main);
        this.spacesDir = spacesDir;
        this.opener = opener;
    }

    /** One space only: the main one (tests, and a gateway that is given no spaces folder). */
    static GatewaySpaces single(Space main) {
        return new GatewaySpaces(main, Optional.empty(), id -> null);
    }

    /** The space with this id, or empty if it is not a valid id, has no record, or too many are open. */
    Optional<Space> get(String spaceId) {
        String id = SpaceIds.orMain(spaceId);
        Space known = open.get(id);
        if (known != null) {
            return Optional.of(known);
        }
        if (!SpaceIds.valid(id) || spacesDir.isEmpty() || open.size() >= MAX_SPACES
                || !Files.isRegularFile(spacesDir.get().resolve(id).resolve("journal.jsonl"))) {
            return Optional.empty();
        }
        return Optional.ofNullable(open.computeIfAbsent(id, opener));
    }

    /** The files of a space other than the main one. */
    Path folder(String spaceId) {
        return spacesDir.orElseThrow().resolve(spaceId);
    }
}
