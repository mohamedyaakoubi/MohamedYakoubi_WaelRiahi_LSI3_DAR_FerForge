package tn.fss.ferforge.load;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import tn.fss.ferforge.common.json.CanonicalJson;

/**
 * Many web viewers at once (design N2), as browsers on the public page: each keeps a WebSocket on
 * the gateway's {@code /live?after=0} and logs every ranking it is pushed, and now and then reads
 * {@code /api/ranking} over HTTP, as a page reload does.
 *
 * <p>Environment: {@code FERFORGE_GATEWAY} (default http://localhost:8080), {@code FERFORGE_ORIGIN}
 * (an origin the gateway allows; the WebSocket handshake is refused without one, threat model T66),
 * {@code FERFORGE_VIEWERS} (default 100), {@code FERFORGE_READ_EVERY_S} (each viewer's HTTP read
 * period, default 15; 0 for none), {@code FERFORGE_DURATION_S} (default 120), {@code FERFORGE_OUT}
 * (default load-viewers.csv), {@code FERFORGE_SOURCE} (default viewers).
 */
final class LoadViewers {

    private LoadViewers() {}

    static int run(Map<String, String> env) throws Exception {
        String gateway = env.getOrDefault("FERFORGE_GATEWAY", "http://localhost:8080").replaceAll("/+$", "");
        String origin = env.getOrDefault("FERFORGE_ORIGIN", "http://localhost:4173");
        int viewers = Integer.parseInt(env.getOrDefault("FERFORGE_VIEWERS", "100"));
        int readEvery = Integer.parseInt(env.getOrDefault("FERFORGE_READ_EVERY_S", "15"));
        long durationMillis = Long.parseLong(env.getOrDefault("FERFORGE_DURATION_S", "120")) * 1000;
        Path out = Path.of(env.getOrDefault("FERFORGE_OUT", "load-viewers.csv"));
        String source = env.getOrDefault("FERFORGE_SOURCE", "viewers");
        URI live = URI.create(gateway.replaceFirst("^http", "ws") + "/live?after=0");
        URI ranking = URI.create(gateway + "/api/ranking");
        System.out.println(source + ": " + viewers + " viewers on " + live.getPath() + " for " + durationMillis / 1000 + " s");

        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        ScheduledExecutorService reads = Executors.newScheduledThreadPool(4);
        List<WebSocket> sockets = new ArrayList<>();
        try (EventLog log = EventLog.open(out, source)) {
            Random random = new Random(viewers);
            for (int i = 1; i <= viewers; i++) {
                String who = String.format(Locale.ROOT, "viewer-%03d", i);
                try {
                    sockets.add(http.newWebSocketBuilder().header("Origin", origin).connectTimeout(Duration.ofSeconds(10))
                            .buildAsync(live, new Listener(who, log)).get(15, TimeUnit.SECONDS));
                    log.add(EventLog.WS_OPEN, who, "", "");
                } catch (Exception e) {
                    log.add(EventLog.ERROR, who, "ws-open", rootName(e));
                }
                if (readEvery > 0) {
                    long first = (long) (random.nextDouble() * readEvery * 1000);
                    reads.scheduleAtFixedRate(() -> read(http, ranking, origin, who, log), first, readEvery * 1000L, TimeUnit.MILLISECONDS);
                }
                Thread.sleep(20); // a room opening the page over a few seconds, not one instant
            }
            Thread.sleep(durationMillis);
            reads.shutdownNow();
            for (WebSocket socket : sockets) {
                socket.sendClose(WebSocket.NORMAL_CLOSURE, "end of the load run");
            }
            Thread.sleep(500);
        }
        System.out.println(source + ": done, log in " + out);
        return 0;
    }

    private static void read(HttpClient http, URI uri, String origin, String who, EventLog log) {
        long start = System.nanoTime();
        try {
            HttpResponse<Void> answer = http.send(HttpRequest.newBuilder(uri).header("Origin", origin)
                    .timeout(Duration.ofSeconds(10)).GET().build(), HttpResponse.BodyHandlers.discarding());
            log.add(EventLog.HTTP, who, uri.getPath(),
                    answer.statusCode() + ":" + String.format(Locale.ROOT, "%.2f", (System.nanoTime() - start) / 1e6));
        } catch (Exception e) {
            log.add(EventLog.ERROR, who, "http", rootName(e));
        }
    }

    private static String rootName(Throwable e) {
        Throwable t = e;
        while (t.getCause() != null && t.getCause() != t) {
            t = t.getCause();
        }
        return t.getClass().getSimpleName();
    }

    /** Logs each pushed ranking by its number; a message may arrive in parts. */
    static final class Listener implements WebSocket.Listener {

        private final String who;
        private final EventLog log;
        private final StringBuilder parts = new StringBuilder();

        Listener(String who, EventLog log) {
            this.who = who;
            this.log = log;
        }

        @Override
        public CompletionStage<?> onText(WebSocket socket, CharSequence data, boolean last) {
            parts.append(data);
            if (last) {
                String text = parts.toString();
                parts.setLength(0);
                try {
                    Map<String, Object> message = CanonicalJson.read(text);
                    if ("ranking".equals(message.get("type")) && message.get("seq") instanceof Number seq) {
                        log.add(EventLog.WS_EVENT, who, String.valueOf(seq.longValue()), "");
                    }
                } catch (RuntimeException e) {
                    log.add(EventLog.ERROR, who, "ws-message", e.getClass().getSimpleName());
                }
            }
            socket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket socket, int statusCode, String reason) {
            if (statusCode != WebSocket.NORMAL_CLOSURE) {
                log.add(EventLog.WS_CLOSED, who, String.valueOf(statusCode), "");
            }
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public void onError(WebSocket socket, Throwable error) {
            log.add(EventLog.WS_CLOSED, who, "error", error.getClass().getSimpleName());
        }
    }
}
