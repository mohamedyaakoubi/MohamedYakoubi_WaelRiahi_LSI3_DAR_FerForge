package tn.fss.ferforge.messaging;

import jakarta.jms.Connection;
import jakarta.jms.JMSException;
import jakarta.jms.Session;
import jakarta.jms.TextMessage;
import java.util.function.Consumer;
import org.apache.activemq.ActiveMQConnectionFactory;

/**
 * Receives the JSON text messages of one topic asynchronously (a JMS listener, as in the course's
 * consumer) and hands each one to a callback. Anything that is not a text message is ignored.
 */
public final class EventSubscriber implements AutoCloseable {

    private final Connection connection;

    public EventSubscriber(String brokerUrl, String topic, Consumer<String> onJson) throws JMSException {
        this.connection = new ActiveMQConnectionFactory(brokerUrl).createConnection();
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
