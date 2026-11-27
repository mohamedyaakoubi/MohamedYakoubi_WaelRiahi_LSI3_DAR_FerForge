package tn.fss.ferforge.messaging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.apache.activemq.broker.BrokerService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** F6 with a real ActiveMQ broker (in this JVM): every subscriber receives what is published. */
class TopicRoundTripTest {

    private BrokerService broker;
    private String url;

    @BeforeEach
    void startBroker() throws Exception {
        broker = new BrokerService();
        broker.setPersistent(false);
        broker.setUseJmx(false);
        broker.setBrokerName("test-" + System.nanoTime());
        url = broker.addConnector("tcp://127.0.0.1:0").getPublishableConnectString();
        broker.start();
        broker.waitUntilStarted();
    }

    @AfterEach
    void stopBroker() throws Exception {
        broker.stop();
        broker.waitUntilStopped();
    }

    @Test
    void twoSubscribersBothReceiveTheRanking() throws Exception {
        var received = new CopyOnWriteArrayList<RankingEvent>();
        var latch = new CountDownLatch(2);
        try (var first = new EventSubscriber(url, Topics.RANKING, json -> { received.add(RankingEvent.fromJson(json)); latch.countDown(); });
             var second = new EventSubscriber(url, Topics.RANKING, json -> { received.add(RankingEvent.fromJson(json)); latch.countDown(); });
             var publisher = new EventPublisher(url)) {
            var event = new RankingEvent(1, "R1", 300, List.of(new RankingEvent.Row("team-a", "Team A", 75, 1)));
            publisher.publish(Topics.RANKING, event.toJson());
            assertTrue(latch.await(5, TimeUnit.SECONDS), "both subscribers should receive the event");
        }
        assertEquals(2, received.size());
        assertEquals("team-a", received.get(0).rows().get(0).teamId());
    }
}
