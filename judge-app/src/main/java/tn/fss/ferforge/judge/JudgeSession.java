package tn.fss.ferforge.judge;

import java.net.InetSocketAddress;
import tn.fss.ferforge.common.crypto.ClientIdentity;

/**
 * One connection of the judge's app to the server (design F5, F7, F18): the client, the outbox's
 * delivery loop and the presence heartbeat, opened together and closed together, so the window
 * holds one thing per connection.
 */
final class JudgeSession implements AutoCloseable {

    final JudgeClient client;
    final Delivery delivery;
    final CommentAdvisor advisor;
    private final DeliveryLoop loop;
    private final HeartbeatSender heartbeat;

    private JudgeSession(JudgeClient client, Delivery delivery, CommentAdvisor advisor, DeliveryLoop loop, HeartbeatSender heartbeat) {
        this.client = client;
        this.delivery = delivery;
        this.advisor = advisor;
        this.loop = loop;
        this.heartbeat = heartbeat;
    }

    /**
     * Looks the server up, starts sending the outbox (anything left from before leaves now) and the
     * heartbeat to {@code presencePort} on the same server.
     */
    static JudgeSession open(String server, int registryPort, int presencePort, ClientIdentity identity, Outbox outbox,
                             Runnable afterDelivery) throws Exception {
        JudgeClient client = JudgeClient.connect(server, registryPort, identity);
        Delivery delivery = new Delivery(outbox, null, () -> JudgeClient.lookUp(server, registryPort), client::pinnedServerKey,
                Math::random, identity::spaceId);
        DeliveryLoop loop = new DeliveryLoop(delivery, afterDelivery);
        HeartbeatSender heartbeat = new HeartbeatSender(new InetSocketAddress(server, presencePort), identity,
                System::currentTimeMillis);
        heartbeat.start();
        loop.wake();
        CommentAdvisor advisor = new CommentAdvisor(() -> JudgeClient.lookUpAi(server, registryPort), identity, Thread::sleep);
        return new JudgeSession(client, delivery, advisor, loop, heartbeat);
    }

    /** An evaluation was just added to the outbox: send now. */
    void wake() {
        loop.wake();
    }

    @Override
    public void close() {
        loop.close();
        heartbeat.close();
    }
}
