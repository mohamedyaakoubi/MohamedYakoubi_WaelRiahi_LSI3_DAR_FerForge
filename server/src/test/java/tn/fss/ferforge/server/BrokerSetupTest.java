package tn.fss.ferforge.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.apache.activemq.broker.BrokerService;
import org.apache.activemq.broker.region.policy.LastImageSubscriptionRecoveryPolicy;
import org.apache.activemq.broker.region.policy.PolicyEntry;
import org.apache.activemq.command.ActiveMQTopic;
import org.junit.jupiter.api.Test;
import tn.fss.ferforge.messaging.Topics;

/** Design section 6 and ADR 0013: the embedded broker's settings. */
class BrokerSetupTest {

    @Test
    void theBrokerHasItsNameNoMessageStoreAndNoJmx() {
        BrokerService broker = BrokerSetup.broker("ferforge");
        assertEquals("ferforge", broker.getBrokerName(), "the name in the server's log lines");
        assertFalse(broker.isPersistent(), "live views need the latest state only; the record is the store");
        assertFalse(broker.isUseJmx(), "no management port to protect");
    }

    @Test
    void theRankingTopicKeepsItsLastMessageForEveryNewSubscriber() {
        PolicyEntry ranking = BrokerSetup.catchUpPolicy().getEntryFor(new ActiveMQTopic(Topics.RANKING));
        assertTrue(ranking.getSubscriptionRecoveryPolicy() instanceof LastImageSubscriptionRecoveryPolicy);
        assertTrue(ranking.isAlwaysRetroactive());
    }

    @Test
    void thePresenceTopicKeepsItsLastMessageForTheConsole() {
        PolicyEntry presence = BrokerSetup.catchUpPolicy().getEntryFor(new ActiveMQTopic(Topics.PRESENCE));
        assertTrue(presence.getSubscriptionRecoveryPolicy() instanceof LastImageSubscriptionRecoveryPolicy);
        assertTrue(presence.isAlwaysRetroactive());
    }
}
