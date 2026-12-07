package tn.fss.ferforge.messaging;

import tn.fss.ferforge.common.space.SpaceIds;

/**
 * JMS topic names (design section 6). Only JSON text messages are published on them. Each space
 * (tenant) has its own pair; the main space keeps the names it had before spaces existed.
 */
public final class Topics {

    /** Live ranking after each accepted score, in the main space. */
    public static final String RANKING = "ferforge.ranking";

    /** Who is here, every 2 s, for the organizer's console (private network only), in the main space. */
    public static final String PRESENCE = "ferforge.presence";

    private Topics() {}

    public static String ranking(String spaceId) {
        return SpaceIds.MAIN.equals(SpaceIds.orMain(spaceId)) ? RANKING : RANKING + "." + spaceId;
    }

    public static String presence(String spaceId) {
        return SpaceIds.MAIN.equals(SpaceIds.orMain(spaceId)) ? PRESENCE : PRESENCE + "." + spaceId;
    }

    /** The space a topic name belongs to, or null if it is not a ranking topic. */
    public static String spaceOfRanking(String topic) {
        if (RANKING.equals(topic)) {
            return SpaceIds.MAIN;
        }
        return topic != null && topic.startsWith(RANKING + ".") ? topic.substring(RANKING.length() + 1) : null;
    }
}
