package tn.fss.ferforge.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.apache.activemq.broker.BrokerService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tn.fss.ferforge.messaging.EventPublisher;
import tn.fss.ferforge.messaging.EventSubscriber;
import tn.fss.ferforge.messaging.RankingEvent;
import tn.fss.ferforge.messaging.Topics;

/** F6, ADR 0013 and threat model T37: a screen that starts late gets the current ranking at once. */
class CatchUpTest {

    private static final String PASSWORD = BrokerSetup.newPassword();

    private BrokerService broker;
    private String url;

    private void start(BrokerService chosen) throws Exception {
        broker = chosen;
        url = broker.addConnector("tcp://127.0.0.1:0").getPublishableConnectString();
        broker.start();
        broker.waitUntilStarted();
    }

    @AfterEach
    void stop() throws Exception {
        if (broker == null) {
            return; // a test of the policy alone starts no broker
        }
        broker.stop();
        broker.waitUntilStopped();
    }

    private void publish(String topic, long seq) throws Exception {
        try (EventPublisher publisher = new EventPublisher(url, BrokerSetup.PUBLISHER, PASSWORD)) {
            publisher.publish(topic, new RankingEvent(seq, "R1", 300,
                    List.of(new RankingEvent.Row("team-a", "Team A", (int) seq * 10, 1))).toJson());
        }
    }

    private EventSubscriber subscribe(String topic, BlockingQueue<Long> received) throws Exception {
        return new EventSubscriber(url, topic, json -> received.add(RankingEvent.fromJson(json).seq()));
    }

    @Test
    void aLateSubscriberGetsTheLastRankingAndOnlyTheLast() throws Exception {
        start(BrokerSetup.broker("catch-up-" + System.nanoTime(), PASSWORD));
        publish(Topics.RANKING, 1);
        publish(Topics.RANKING, 2);
        BlockingQueue<Long> received = new LinkedBlockingQueue<>();
        try (EventSubscriber late = subscribe(Topics.RANKING, received)) {
            assertEquals(2L, received.poll(5, TimeUnit.SECONDS));
            assertNull(received.poll(500, TimeUnit.MILLISECONDS), "the older ranking is not replayed");
            publish(Topics.RANKING, 3);
            assertEquals(3L, received.poll(5, TimeUnit.SECONDS), "live events still arrive");
        }
    }

    @Test
    void withoutThePolicyALateSubscriberWaitsForTheNextRanking() throws Exception {
        BrokerService plain = new BrokerService();
        plain.setBrokerName("plain-" + System.nanoTime());
        plain.setPersistent(false);
        plain.setUseJmx(false);
        start(plain);
        publish(Topics.RANKING, 1);
        BlockingQueue<Long> received = new LinkedBlockingQueue<>();
        try (EventSubscriber late = subscribe(Topics.RANKING, received)) {
            assertNull(received.poll(1, TimeUnit.SECONDS), "this is what the policy changes");
        }
    }

    @Test
    void aScreenThatReconnectsAfterABrokerRestartGetsTheRankingPublishedMeanwhile() throws Exception {
        int port;
        try (java.net.ServerSocket free = new java.net.ServerSocket(0)) {
            port = free.getLocalPort();
        }
        broker = BrokerSetup.broker("restart-a-" + System.nanoTime(), PASSWORD);
        broker.addConnector("tcp://127.0.0.1:" + port);
        broker.start();
        broker.waitUntilStarted();
        url = "tcp://127.0.0.1:" + port;
        BlockingQueue<Long> received = new LinkedBlockingQueue<>();
        try (EventSubscriber screen = new EventSubscriber(tn.fss.ferforge.messaging.BrokerUrls.reconnecting("127.0.0.1", port),
                Topics.RANKING, json -> received.add(RankingEvent.fromJson(json).seq()))) {
            publish(Topics.RANKING, 1);
            assertEquals(1L, received.poll(5, TimeUnit.SECONDS));
            broker.stop();
            broker.waitUntilStopped();
            broker = BrokerSetup.broker("restart-b-" + System.nanoTime(), PASSWORD);
            broker.addConnector("tcp://127.0.0.1:" + port);
            broker.start();
            broker.waitUntilStarted();
            publish(Topics.RANKING, 2); // at once, as the server does at start: the screen may not be back yet
            assertEquals(2L, received.poll(20, TimeUnit.SECONDS), "live or replayed when it subscribes again");
        }
    }

    @Test
    void onlyTheRankingTopicsKeepTheirLastMessage() {
        // another ferforge topic is the server's alone (T117), so the rule is checked on the policy itself
        for (String topic : List.of("ferforge.other", Topics.PRESENCE, Topics.presence("dar-class"))) {
            var entry = BrokerSetup.catchUpPolicy().getEntryFor(new org.apache.activemq.command.ActiveMQTopic(topic));
            assertNull(entry.getSubscriptionRecoveryPolicy(), topic + " keeps no last message");
        }
    }
}
