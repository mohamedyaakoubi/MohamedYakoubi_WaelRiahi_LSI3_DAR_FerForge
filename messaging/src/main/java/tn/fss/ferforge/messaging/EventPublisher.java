package tn.fss.ferforge.messaging;

import jakarta.jms.Connection;
import jakarta.jms.DeliveryMode;
import jakarta.jms.JMSException;
import jakarta.jms.MessageProducer;
import jakarta.jms.Session;
import java.util.HashMap;
import java.util.Map;
import org.apache.activemq.ActiveMQConnectionFactory;

/**
 * Publishes JSON text messages on JMS topics. One connection and one session for the publisher;
 * {@link #publish} is synchronized because a JMS session must not be used by two threads at once.
 */
public final class EventPublisher implements AutoCloseable {

    private final Connection connection;
    private final Session session;
    private final Map<String, MessageProducer> producers = new HashMap<>();

    public EventPublisher(String brokerUrl) throws JMSException {
        this.connection = new ActiveMQConnectionFactory(brokerUrl).createConnection();
        this.session = connection.createSession(false, Session.AUTO_ACKNOWLEDGE);
        connection.start();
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
