package tn.fss.ferforge.server;

import java.util.List;
import org.apache.activemq.broker.BrokerService;
import org.apache.activemq.broker.region.policy.LastImageSubscriptionRecoveryPolicy;
import org.apache.activemq.broker.region.policy.PolicyEntry;
import org.apache.activemq.broker.region.policy.PolicyMap;
import tn.fss.ferforge.messaging.Topics;

/**
 * The embedded broker (design section 6, ADR 0013): no message store and no JMX, and a ranking
 * topic that keeps its last message and hands it to each new subscriber, so a screen that starts
 * or reconnects shows the current ranking at once. ActiveMQ replays the recovery policy's messages
 * to a new subscriber when the topic is always retroactive, so screens need no special option.
 */
final class BrokerSetup {

    private BrokerSetup() {}

    static PolicyMap catchUpPolicy() {
        PolicyEntry ranking = new PolicyEntry();
        ranking.setTopic(Topics.RANKING);
        ranking.setSubscriptionRecoveryPolicy(new LastImageSubscriptionRecoveryPolicy());
        ranking.setAlwaysRetroactive(true);
        PolicyMap policies = new PolicyMap();
        policies.setPolicyEntries(List.of(ranking));
        return policies;
    }

    static BrokerService broker(String name) {
        BrokerService broker = new BrokerService();
        broker.setBrokerName(name);
        broker.setPersistent(false);
        broker.setUseJmx(false);
        broker.setDestinationPolicy(catchUpPolicy());
        return broker;
    }
}
