package tn.fss.ferforge.messaging;

import java.util.List;
import org.apache.activemq.ActiveMQConnectionFactory;

/** One place that builds JMS connection factories, with object messages refused (threat model T1). */
final class Jms {

    private Jms() {}

    static ActiveMQConnectionFactory factory(String brokerUrl) {
        var factory = new ActiveMQConnectionFactory(brokerUrl);
        // Only text messages are used. An ObjectMessage would be Java deserialization, so no package is
        // trusted for it at all (ActiveMQ otherwise trusts a default list of packages).
        factory.setTrustAllPackages(false);
        factory.setTrustedPackages(List.of());
        return factory;
    }
}
