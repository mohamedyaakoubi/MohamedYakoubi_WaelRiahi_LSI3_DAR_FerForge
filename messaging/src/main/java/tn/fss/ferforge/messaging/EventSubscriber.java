package tn.fss.ferforge.messaging;

import jakarta.jms.JMSException;
import jakarta.jms.Session;
import jakarta.jms.TextMessage;
import java.util.function.Consumer;
import org.apache.activemq.ActiveMQConnection;
import org.apache.activemq.transport.DefaultTransportListener;

/**
 * Receives the JSON text messages of one topic asynchronously (a JMS listener, as in the course's
 * consumer) and hands each one to a callback. Anything that is not a text message is ignored. With
 * a reconnecting broker address ({@link BrokerUrls#reconnecting}), the connection comes back by
 * itself after a cut or a broker restart, and a watcher can show it (threat model T37).
 */
public final class EventSubscriber implements AutoCloseable {

    /** Told when the connection to the broker breaks and when it is back. */
    public interface ConnectionWatcher {
        void interrupted();

        void resumed();
    }

    private final ActiveMQConnection connection;

    public EventSubscriber(String brokerUrl, String topic, Consumer<String> onJson) throws JMSException {
        this(brokerUrl, topic, onJson, null);
    }

    public EventSubscriber(String brokerUrl, String topic, Consumer<String> onJson, ConnectionWatcher watcher) throws JMSException {
        this.connection = (ActiveMQConnection) Jms.factory(brokerUrl).createConnection();
        if (watcher != null) {
            connection.addTransportListener(new DefaultTransportListener() {
                @Override
                public void transportInterupted() { // ActiveMQ's own spelling
                    watcher.interrupted();
                }

                @Override
                public void transportResumed() {
                    watcher.resumed();
                }
            });
        }
        Session session = connection.createSession(false, Session.AUTO_ACKNOWLEDGE);
        session.createConsumer(session.createTopic(topic)).setMessageListener(message -> {
            try {
                if (message instanceof TextMessage text) {
                    onJson.accept(text.getText());
                }
            } catch (JMSException e) {
                // a broken message must not stop the listener; the next event repairs the view
            }
        });
        connection.start();
    }

    @Override
    public void close() throws JMSException {
        connection.close();
    }
}
