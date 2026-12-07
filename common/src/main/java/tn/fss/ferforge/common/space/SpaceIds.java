package tn.fss.ferforge.common.space;

import java.util.regex.Pattern;

/**
 * Spaces (tenants): each organizer runs their own events, codes, judges and record in a space of
 * its own on the same server. The server owner's space is {@link #MAIN}; it holds the record the
 * server had before spaces existed, and its organizer creates the other spaces.
 */
public final class SpaceIds {

    /** The server owner's space. */
    public static final String MAIN = "main";

    /** A space id: lower-case letters, digits and dashes, short enough to name a folder and an event. */
    public static final Pattern ID = Pattern.compile("[a-z0-9](?:[a-z0-9-]{0,18}[a-z0-9])?");

    private SpaceIds() {}

    /** The space to use for a value that may be missing: an empty or null id means the main space. */
    public static String orMain(String spaceId) {
        return spaceId == null || spaceId.isBlank() ? MAIN : spaceId;
    }

    /**
     * The name a space's record goes by outside the server (the off-site copy's rows, the Hedera
     * anchors): the event folder for the main space, the folder and the space id for another, at most
     * 40 characters.
     */
    public static String eventName(String base, String spaceId) {
        if (MAIN.equals(orMain(spaceId))) {
            return base;
        }
        String head = base.length() + 1 + spaceId.length() > 40 ? base.substring(0, 39 - spaceId.length()) : base;
        return head + "-" + spaceId;
    }

    public static boolean valid(String spaceId) {
        return spaceId != null && ID.matcher(spaceId).matches();
    }
}
