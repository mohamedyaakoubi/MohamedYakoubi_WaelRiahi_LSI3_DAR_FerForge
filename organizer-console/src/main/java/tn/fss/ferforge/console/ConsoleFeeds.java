package tn.fss.ferforge.console;

import jakarta.jms.JMSException;
import java.util.function.Consumer;
import tn.fss.ferforge.messaging.BrokerUrls;
import tn.fss.ferforge.messaging.EventSubscriber;
import tn.fss.ferforge.messaging.PresenceEvent;
import tn.fss.ferforge.messaging.Topics;

/**
 * The console's two live feeds through JMS (design F7, F17): the presence picture and the ranking.
 * Both reconnect by themselves through the failover transport and catch up from the broker's last
 * message (ADR 0013), so they are opened and closed together.
 */
final class ConsoleFeeds implements AutoCloseable {

    private final EventSubscriber presence;
    private final EventSubscriber ranking;

    private ConsoleFeeds(EventSubscriber presence, EventSubscriber ranking) {
        this.presence = presence;
        this.ranking = ranking;
    }

    /** Subscribes to both topics; the failover transport may wait here until the broker answers. */
    static ConsoleFeeds open(String server, String spaceId, Consumer<PresenceEvent> onPresence, Runnable onRanking,
                             EventSubscriber.ConnectionWatcher watcher) throws JMSException {
        String broker = BrokerUrls.reconnecting(server, BrokerUrls.PORT);
        EventSubscriber presence = new EventSubscriber(broker, Topics.presence(spaceId), json -> onPresence.accept(PresenceEvent.fromJson(json)),
                watcher);
        try {
            return new ConsoleFeeds(presence, new EventSubscriber(broker, Topics.ranking(spaceId), json -> onRanking.run()));
        } catch (JMSException | RuntimeException e) {
            presence.close();
            throw e;
        }
    }

    @Override
    public void close() throws JMSException {
        try {
            presence.close();
        } finally {
            ranking.close();
        }
    }
}
