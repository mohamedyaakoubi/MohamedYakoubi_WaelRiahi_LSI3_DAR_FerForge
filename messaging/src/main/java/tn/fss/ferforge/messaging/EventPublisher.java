package tn.fss.ferforge.messaging;

import jakarta.jms.Connection;
import jakarta.jms.DeliveryMode;
import jakarta.jms.JMSException;
import jakarta.jms.MessageProducer;
import jakarta.jms.Session;
import java.util.HashMap;
import java.util.Map;

/**
 * Publishes JSON text messages on JMS topics. One connection and one session for the publisher;
 * {@link #publish} is synchronized because a JMS session must not be used by two threads at once.
 * The connection is not started: starting is only needed to receive messages.
 */
public final class EventPublisher implements AutoCloseable {

    private final Connection connection;
    private final Session session;
    private final Map<String, MessageProducer> producers = new HashMap<>();

    public EventPublisher(String brokerUrl) throws JMSException {
        this(Jms.factory(brokerUrl).createConnection());
    }

    /** A publisher that logs in, for a broker that lets only its own server write (threat model T77). */
    public EventPublisher(String brokerUrl, String user, String password) throws JMSException {
        this(Jms.factory(brokerUrl).createConnection(user, password));
    }

    private EventPublisher(Connection connection) throws JMSException {
        this.connection = connection;
        try {
            this.session = connection.createSession(false, Session.AUTO_ACKNOWLEDGE); // the broker checks the login here
        } catch (JMSException e) {
            connection.close();
            throw e;
        }
    }

    public synchronized void publish(String topic, String json) throws JMSException {
        MessageProducer producer = producers.get(topic);
        if (producer == null) {
            producer = session.createProducer(session.createTopic(topic));
            // live views only need the latest state; slice S3 adds catch-up from the record
            producer.setDeliveryMode(DeliveryMode.NON_PERSISTENT);
            producers.put(topic, producer);
        }
        producer.send(session.createTextMessage(json));
    }

    @Override
    public synchronized void close() throws JMSException {
        connection.close();
    }
}
