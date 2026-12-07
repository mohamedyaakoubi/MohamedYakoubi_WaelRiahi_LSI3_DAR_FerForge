package tn.fss.ferforge.gateway;

import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.server.Handler;
import org.eclipse.jetty.server.HttpConfiguration;
import org.eclipse.jetty.server.HttpConnectionFactory;
import org.eclipse.jetty.server.Request;
import org.eclipse.jetty.server.Response;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import org.eclipse.jetty.server.handler.ResourceHandler;
import org.eclipse.jetty.util.Callback;
import org.eclipse.jetty.util.Fields;
import org.eclipse.jetty.util.resource.ResourceFactory;
import org.eclipse.jetty.websocket.api.Session;
import org.eclipse.jetty.websocket.server.WebSocketUpgradeHandler;

/**
 * Carries {@link GatewayApi} and {@link LiveHub} over HTTP and WebSocket with Jetty. Only wiring:
 * the rules live in those classes. {@code GatewayEndToEndTest} covers it over real sockets.
 */
final class GatewayServer implements AutoCloseable {

    static final String LIVE_PATH = "/live";

    private final Server server = new Server();
    private final ServerConnector connector;

    GatewayServer(String host, int port, GatewayApi api, LiveHub hub, Cors cors, Set<String> proxies, Optional<Path> webDir)
            throws Exception {
        this(host, port, api, id -> tn.fss.ferforge.common.space.SpaceIds.MAIN.equals(id) ? Optional.of(hub) : Optional.empty(),
                cors, proxies, webDir);
    }

    /** {@code hubs} gives the live hub of a space (tenant): {@code /live?space=<id>}, the main space without it. */
    GatewayServer(String host, int port, GatewayApi api, java.util.function.Function<String, Optional<LiveHub>> hubs, Cors cors,
                  Set<String> proxies, Optional<Path> webDir) throws Exception {
        HttpConfiguration http = new HttpConfiguration();
        http.setSendServerVersion(false);
        http.setRequestHeaderSize(8 * 1024);
        connector = new ServerConnector(server, new HttpConnectionFactory(http));
        connector.setHost(host);
        connector.setPort(port);
        connector.setIdleTimeout(15_000);
        server.addConnector(connector);
        server.setErrorHandler((request, response, callback) -> {
            if (response.getStatus() == 304) { // Jetty sends "not modified" this way too; it has no body
                response.write(true, ByteBuffer.allocate(0), callback);
                return true;
            }
            int status = response.getStatus() >= 400 ? response.getStatus() : 500;
            write(response, callback, new GatewayApi.Answer(status, GatewayApi.error(status, "the request was refused").json(),
                    SecurityHeaders.api()), false);
            return true;
        });

        WebSocketUpgradeHandler live = WebSocketUpgradeHandler.from(server, container -> {
            container.setMaxTextMessageSize(LiveHub.MAX_MESSAGE);
            container.setMaxBinaryMessageSize(LiveHub.MAX_MESSAGE);
            container.setMaxFrameSize(LiveHub.MAX_MESSAGE);
            container.setIdleTimeout(Duration.ofMinutes(5));
            container.addMapping(LIVE_PATH, (request, response, callback) -> {
                long after;
                Optional<LiveHub> hub;
                try {
                    Fields query = Request.extractQueryParameters(request);
                    after = WebInput.after(query.getValue("after"));
                    String space = query.getValue("space");
                    hub = hubs.apply(tn.fss.ferforge.common.space.SpaceIds.orMain(space));
                    if (space != null && !tn.fss.ferforge.common.space.SpaceIds.valid(space)) {
                        hub = Optional.empty();
                    }
                } catch (RuntimeException e) {
                    Response.writeError(request, response, callback, 400);
                    return null;
                }
                if (hub.isEmpty()) {
                    Response.writeError(request, response, callback, 404);
                    return null;
                }
                if (!cors.allowed(request.getHeaders().get(HttpHeader.ORIGIN))) {
                    Response.writeError(request, response, callback, 403);
                    return null;
                }
                return new Browser(hub.get(), address(request, proxies), after);
            });
        });
        Handler answers = new Handler.Abstract() {
            @Override
            public boolean handle(Request request, Response response, Callback callback) throws Exception {
                String path = Request.getPathInContext(request);
                if (webDir.isPresent() && !path.startsWith("/api/") && !path.equals(LIVE_PATH)) {
                    return false; // a file of the page
                }
                write(response, callback, api.handle(read(request, path, proxies)), "HEAD".equals(request.getMethod()));
                return true;
            }
        };
        live.setHandler(webDir.isPresent() ? new Handler.Sequence(answers, new Pages(webDir.get(), server)) : answers);
        server.setHandler(live);
        server.start();
    }

    int port() {
        return connector.getLocalPort();
    }

    @Override
    public void close() throws Exception {
        server.stop();
    }

    private static GatewayApi.Request read(Request request, String path, Set<String> proxies) throws Exception {
        Map<String, List<String>> query = new TreeMap<>();
        try {
            for (Fields.Field f : Request.extractQueryParameters(request)) {
                query.put(f.getName(), new ArrayList<>(f.getValues()));
            }
        } catch (RuntimeException e) {
            query.put("", List.of()); // a query that cannot be read is an unknown one
        }
        byte[] body;
        try (InputStream in = Request.asInputStream(request)) {
            body = in.readNBytes(WebJson.MAX_BODY_BYTES + 1); // one byte over is enough to refuse it
        }
        return new GatewayApi.Request(request.getMethod(), path, query, request.getHeaders().get(HttpHeader.ORIGIN),
                request.getHeaders().get(HttpHeader.CONTENT_TYPE), request.getHeaders().get("Access-Control-Request-Method"),
                body, address(request, proxies));
    }

    private static String address(Request request, Set<String> proxies) {
        return ClientAddress.of(Request.getRemoteAddr(request), String.join(",", request.getHeaders().getValuesList("X-Forwarded-For")),
                proxies);
    }

    private static void write(Response response, Callback callback, GatewayApi.Answer answer, boolean headOnly) {
        response.setStatus(answer.status());
        answer.headers().forEach(response.getHeaders()::put);
        byte[] bytes = answer.json().getBytes(StandardCharsets.UTF_8);
        if (bytes.length > 0) {
            response.getHeaders().put(HttpHeader.CONTENT_TYPE, "application/json; charset=utf-8");
            response.getHeaders().put(HttpHeader.CONTENT_LENGTH, bytes.length);
        }
        response.write(true, headOnly ? ByteBuffer.allocate(0) : ByteBuffer.wrap(bytes), callback);
    }

    /** The built page, for local tests: files of one folder, no listing, GET and HEAD only. */
    private static final class Pages extends Handler.Wrapper {
        Pages(Path dir, Server server) {
            ResourceHandler files = new ResourceHandler();
            files.setBaseResource(ResourceFactory.of(server).newResource(dir));
            files.setDirAllowed(false);
            setHandler(files);
        }

        @Override
        public boolean handle(Request request, Response response, Callback callback) throws Exception {
            if (!Set.of("GET", "HEAD").contains(request.getMethod())) {
                Response.writeError(request, response, callback, 405);
                return true;
            }
            SecurityHeaders.page().forEach(response.getHeaders()::put);
            return super.handle(request, response, callback);
        }
    }

    /** One browser's WebSocket, as Jetty calls it. Public because Jetty looks its methods up. */
    public static final class Browser implements Session.Listener.AutoDemanding, LiveHub.Client {
        private final LiveHub hub;
        private final String address;
        private final long after;
        private volatile Session session;

        Browser(LiveHub hub, String address, long after) {
            this.hub = hub;
            this.address = address;
            this.after = after;
        }

        @Override
        public void onWebSocketOpen(Session opened) {
            session = opened;
            hub.open(this, after);
        }

        @Override
        public void onWebSocketText(String text) {
            hub.message(this, text);
        }

        @Override
        public void onWebSocketBinary(ByteBuffer payload, org.eclipse.jetty.websocket.api.Callback callback) {
            callback.succeed();
            hub.message(this, "");
        }

        @Override
        public void onWebSocketClose(int code, String reason, org.eclipse.jetty.websocket.api.Callback callback) {
            hub.closed(this);
            callback.succeed();
        }

        @Override
        public void onWebSocketError(Throwable cause) {
            hub.closed(this);
        }

        @Override
        public String address() {
            return address;
        }

        @Override
        public void send(String text, Runnable done) {
            session.sendText(text, org.eclipse.jetty.websocket.api.Callback.from(done, failure -> done.run()));
        }

        @Override
        public void close(int code, String reason) {
            session.close(code, reason, org.eclipse.jetty.websocket.api.Callback.NOOP);
        }
    }
}
