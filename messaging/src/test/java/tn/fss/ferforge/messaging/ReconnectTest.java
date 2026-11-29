package tn.fss.ferforge.messaging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.ServerSocket;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.apache.activemq.broker.BrokerService;
import org.junit.jupiter.api.Test;

/** N7, threat model T37 and the S3 failure rows: a screen's subscription survives a broker restart. */
class ReconnectTest {

    private static BrokerService startBroker(int port) throws Exception {
        BrokerService broker = new BrokerService();
        broker.setPersistent(false);
        broker.setUseJmx(false);
        broker.setBrokerName("reconnect-" + System.nanoTime());
        broker.addConnector("tcp://127.0.0.1:" + port);
        broker.start();
        broker.waitUntilStarted();
        return broker;
    }

    private static void publish(int port, long seq) throws Exception {
        try (EventPublisher publisher = new EventPublisher("tcp://127.0.0.1:" + port)) {
            publisher.publish(Topics.RANKING, new RankingEvent(seq, "R1", 300,
                    List.of(new RankingEvent.Row("team-a", "Team A", 150, 1))).toJson());
        }
    }

    @Test
    void theAddressReconnectsByItself() {
        assertEquals("failover:(tcp://ferforge-1:61616)?initialReconnectDelay=500&maxReconnectDelay=5000",
                BrokerUrls.reconnecting("ferforge-1", BrokerUrls.PORT));
    }

    @Test
    void afterABrokerRestartTheSameSubscriptionReceivesAgain() throws Exception {
        int port;
        try (ServerSocket free = new ServerSocket(0)) {
            port = free.getLocalPort();
        }
        BrokerService broker = startBroker(port);
        BlockingQueue<Long> received = new LinkedBlockingQueue<>();
        CountDownLatch interrupted = new CountDownLatch(1);
        CountDownLatch resumed = new CountDownLatch(1);
        EventSubscriber.ConnectionWatcher watcher = new EventSubscriber.ConnectionWatcher() {
            @Override
            public void interrupted() {
                interrupted.countDown();
            }

            @Override
            public void resumed() {
                resumed.countDown();
            }
        };
        try (EventSubscriber subscriber = new EventSubscriber(BrokerUrls.reconnecting("127.0.0.1", port), Topics.RANKING,
                json -> received.add(RankingEvent.fromJson(json).seq()), watcher)) {
            publish(port, 1);
            assertEquals(1L, received.poll(5, TimeUnit.SECONDS));

            broker.stop();
            broker.waitUntilStopped();
            assertTrue(interrupted.await(10, TimeUnit.SECONDS), "the screen learns the broker is gone");

            broker = startBroker(port);
            assertTrue(resumed.await(20, TimeUnit.SECONDS), "the screen reconnects by itself");
            // "resumed" can come a moment before the subscription is registered again, so an event
            // published in that moment is missed on a plain topic (the ranking topic's last-message
            // policy covers it, ADR 0013); here, keep publishing until a new one arrives
            Long next = null;
            long giveUp = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
            for (long seq = 2; next == null && System.nanoTime() < giveUp; seq++) {
                publish(port, seq);
                next = received.poll(200, TimeUnit.MILLISECONDS);
            }
            assertTrue(next != null && next >= 2, "the subscription was restored");
        } finally {
            broker.stop();
            broker.waitUntilStopped();
        }
    }
}
