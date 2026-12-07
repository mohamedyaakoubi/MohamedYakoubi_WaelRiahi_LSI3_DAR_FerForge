package tn.fss.ferforge.console;

import jakarta.jms.JMSException;
import tn.fss.ferforge.messaging.BrokerUrls;
import tn.fss.ferforge.messaging.EventSubscriber;
import tn.fss.ferforge.messaging.Topics;

/**
 * The console's live feed through JMS (design F17): the ranking of its space. It reconnects by
 * itself through the failover transport and catches up from the broker's last message (ADR 0013).
 * Presence is not here: it is the organizer's alone, so the console asks for it with a signed
 * command (threat model T117).
 */
final class ConsoleFeeds implements AutoCloseable {

    private final EventSubscriber ranking;

    private ConsoleFeeds(EventSubscriber ranking) {
        this.ranking = ranking;
    }

    /** Subscribes to the space's ranking topic; the failover transport may wait here until the broker answers. */
    static ConsoleFeeds open(String server, String spaceId, Runnable onRanking, EventSubscriber.ConnectionWatcher watcher)
            throws JMSException {
        String broker = BrokerUrls.reconnecting(server, BrokerUrls.PORT);
        return new ConsoleFeeds(new EventSubscriber(broker, Topics.ranking(spaceId), json -> onRanking.run(), watcher));
    }

    @Override
    public void close() throws JMSException {
        ranking.close();
    }
}
