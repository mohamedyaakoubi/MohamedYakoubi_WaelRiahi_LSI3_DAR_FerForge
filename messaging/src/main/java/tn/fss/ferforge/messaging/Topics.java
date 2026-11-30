package tn.fss.ferforge.messaging;

/** JMS topic names (design section 6). Only JSON text messages are published on them. */
public final class Topics {

    /** Live ranking after each accepted score. */
    public static final String RANKING = "ferforge.ranking";

    /** Who is here, every 2 s, for the organizer's console (private network only). */
    public static final String PRESENCE = "ferforge.presence";

    private Topics() {}
}
