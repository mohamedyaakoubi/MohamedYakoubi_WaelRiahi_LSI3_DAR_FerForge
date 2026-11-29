package tn.fss.ferforge.messaging;

/** Broker addresses for the screens (design section 6, threat model T37). */
public final class BrokerUrls {

    /** The broker's port on the private network. */
    public static final int PORT = 61616;

    private BrokerUrls() {}

    /**
     * An address that reconnects by itself: ActiveMQ's failover transport, which tries again after
     * 0.5 s, then waits longer each time up to 5 s, and restores the subscriptions when it is back.
     */
    public static String reconnecting(String host, int port) {
        return "failover:(tcp://" + host + ":" + port + ")?initialReconnectDelay=500&maxReconnectDelay=5000";
    }
}
