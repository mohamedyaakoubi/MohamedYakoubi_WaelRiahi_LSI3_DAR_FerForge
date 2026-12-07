package tn.fss.ferforge.gateway;

import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import tn.fss.ferforge.common.space.SpaceIds;
import tn.fss.ferforge.common.dto.BonusItem;
import tn.fss.ferforge.common.dto.CheckAnswer;
import tn.fss.ferforge.common.dto.Criterion;
import tn.fss.ferforge.common.dto.EnrollResult;
import tn.fss.ferforge.common.dto.Grid;
import tn.fss.ferforge.common.dto.Receipt;
import tn.fss.ferforge.common.dto.RoundView;
import tn.fss.ferforge.common.dto.SystemItem;
import tn.fss.ferforge.common.dto.TeamView;

/**
 * The gateway's HTTP answers, apart from the web server that carries them so that every rule can be
 * tested without a network (design F6, F16, F21). Paths:
 *
 * <ul>
 *   <li>{@code GET /api/ranking}: the latest ranking (team ids, names, averages, counts);</li>
 *   <li>{@code GET /api/round}: the open round, its teams, its grid and its nonce, to build the form;</li>
 *   <li>{@code GET /api/audit}: the audit tool's check of the record, in numbers;</li>
 *   <li>{@code GET /api/record?from=N&limit=M}: public record pages (threat model T61);</li>
 *   <li>{@code POST /api/enroll}: a one-time code and the browser's public key (T69, ADR 0018);</li>
 *   <li>{@code POST /api/evaluations}: an evaluation the browser signed, passed on unchanged (T60);</li>
 *   <li>{@code POST /api/check-comment}: a comment check the browser signed, passed on to the server's AI
 *   service, which checks the signature and the spending caps (design F14 a, T70, T76); the browser asks
 *   again with the same request until the answer is ready;</li>
 *   <li>{@code POST /api/challenge} and {@code POST /api/feedback}: a signed read of the team's comments (T62, T63).</li>
 * </ul>
 *
 * Every action is a {@code POST} with a JSON body, so a browser asks first (CORS preflight), and a
 * request from a page whose origin is not listed is refused (T66). Bodies are limited in size and
 * requests in number per address (T65). Answers are JSON with the security headers (T68).
 */
final class GatewayApi {

    /** A request, as the web server hands it over. {@code query} keeps each name's values in order. */
    record Request(String method, String path, Map<String, List<String>> query, String origin, String contentType,
                   String preflightMethod, byte[] body, String clientAddress) {}

    /** An answer: status, JSON body and headers. */
    record Answer(int status, String json, Map<String, String> headers) {}

    static final int RECORD_PAGE_MAX = 100;
    // a whole class may share one address (the faculty network), so limits per address leave room for it (N2)
    static final int POSTS_PER_MINUTE = 120;
    static final int GETS_PER_MINUTE = 3_000;
    private static final long MINUTE_NANOS = 60_000_000_000L;

    private static final Set<String> GET_PATHS = Set.of("/api/ranking", "/api/round", "/api/audit", "/api/record");
    private static final Set<String> POST_PATHS = Set.of("/api/enroll", "/api/evaluations", "/api/challenge", "/api/feedback",
            "/api/check-comment");

    private final GatewaySpaces spaces;
    private final ServerLink server;
    private final Cors cors;
    private final Challenges challenges;
    private final EnrollGuard enrollGuard;
    private final RateLimiter posts;
    private final RateLimiter gets;

    GatewayApi(RankingFeed feed, RecordView record, ServerLink server, Cors cors,
               Supplier<Map<String, Object>> anchors, LongSupplier nanos) {
        this(GatewaySpaces.single(new GatewaySpaces.Space(SpaceIds.MAIN, feed, record, anchors, null)), server, cors, nanos);
    }

    /** Every path names its space with {@code ?space=<id>}; without it, the main space (spaces are tenants). */
    GatewayApi(GatewaySpaces spaces, ServerLink server, Cors cors, LongSupplier nanos) {
        this.spaces = spaces;
        this.server = server;
        this.cors = cors;
        this.challenges = new Challenges(nanos);
        this.enrollGuard = new EnrollGuard(nanos);
        this.posts = new RateLimiter(POSTS_PER_MINUTE, MINUTE_NANOS, 10_000, nanos);
        this.gets = new RateLimiter(GETS_PER_MINUTE, MINUTE_NANOS, 10_000, nanos);
    }

    Answer handle(Request r) {
        try {
            return withHeaders(route(r), r.origin());
        } catch (WebInput.Refused e) {
            return withHeaders(error(400, e.getMessage()), r.origin());
        } catch (RuntimeException e) {
            return withHeaders(error(500, "the gateway could not answer"), r.origin()); // never the details (T68)
        }
    }

    private Answer route(Request r) {
        boolean get = GET_PATHS.contains(r.path());
        boolean post = POST_PATHS.contains(r.path());
        if (!get && !post) {
            return error(404, "no such path");
        }
        if ("OPTIONS".equals(r.method())) {
            return new Answer(204, "", cors.preflight(r.origin(), r.preflightMethod()));
        }
        if (get && !("GET".equals(r.method()) || "HEAD".equals(r.method()))
                || post && !"POST".equals(r.method())) {
            return new Answer(405, error(405, "method not allowed").json(), Map.of("Allow", get ? "GET, HEAD, OPTIONS" : "POST, OPTIONS"));
        }
        Optional<GatewaySpaces.Space> space = spaces.get(spaceOf(r.query()));
        if (space.isEmpty()) {
            return error(404, "no such space");
        }
        if (post) {
            return action(r, space.get());
        }
        if (!gets.tryAcquire(r.clientAddress())) {
            return error(429, "too many requests; wait a minute");
        }
        GatewaySpaces.Space s = space.get();
        return switch (r.path()) {
            case "/api/ranking" -> ok(s.feed().latest().orElse(WebJson.write(Map.of("type", "none"))));
            case "/api/round" -> round(s);
            case "/api/audit" -> audit(s);
            default -> recordPage(r.query(), s);
        };
    }

    /** The space a request names: at most one {@code space} value; none means the main space. */
    static String spaceOf(Map<String, List<String>> query) {
        List<String> values = query.get("space");
        if (values == null || values.isEmpty()) {
            return SpaceIds.MAIN;
        }
        if (values.size() != 1 || !SpaceIds.valid(values.get(0))) {
            throw new WebInput.Refused("space must be one id of lower-case letters, digits and -");
        }
        return values.get(0);
    }

    private Answer action(Request r, GatewaySpaces.Space space) {
        if (r.origin() != null && !cors.allowed(r.origin())) {
            return error(403, "this page is not allowed to use the gateway");
        }
        if (r.contentType() == null || !r.contentType().toLowerCase(Locale.ROOT).strip().matches("application/json(\\s*;\\s*charset=utf-8)?")) {
            return error(415, "send JSON (Content-Type: application/json)");
        }
        if (r.body() != null && r.body().length > WebJson.MAX_BODY_BYTES) {
            return error(413, "the request is too large");
        }
        if (!posts.tryAcquire(r.clientAddress())) {
            return error(429, "too many requests; wait a minute");
        }
        Map<String, Object> body;
        try {
            body = WebJson.read(r.body());
        } catch (IllegalArgumentException e) {
            return error(400, e.getMessage());
        }
        try {
            return switch (r.path()) {
                case "/api/enroll" -> enroll(WebInput.enrollment(body), r.clientAddress());
                case "/api/evaluations" -> ok(WebJson.write(receipt(server.submit(space.id(), WebInput.evaluation(body)))));
                case "/api/challenge" -> challenge(body);
                case "/api/check-comment" -> ok(WebJson.write(checkAnswer(server.checkComment(space.id(), WebInput.checkRequest(body)))));
                default -> feedback(WebInput.feedbackRequest(body), space);
            };
        } catch (ServerLink.Unavailable e) {
            return error(503, e.getMessage());
        }
    }

    private static Map<String, Object> checkAnswer(CheckAnswer a) {
        return Map.of("state", a.state(), "consistent", a.consistent(), "text", a.text());
    }

    private Answer audit(GatewaySpaces.Space space) {
        Map<String, Object> out = space.record().snapshot().status().toMap();
        out.put("anchors", space.anchors().get());
        return ok(WebJson.write(out));
    }

    private Answer round(GatewaySpaces.Space space) {
        try {
            return ok(WebJson.write(roundMap(server.round(space.id()))));
        } catch (ServerLink.Unavailable e) {
            return error(503, e.getMessage());
        }
    }

    private Answer enroll(WebInput.Enrollment e, String address) throws ServerLink.Unavailable {
        if (!enrollGuard.start(address)) {
            return error(429, "too many wrong codes; wait a minute");
        }
        EnrollResult result;
        boolean failed = false; // a server that cannot be reached is not a wrong code
        try {
            result = server.enroll(e.code(), e.publicKey());
            failed = !result.accepted();
        } finally {
            enrollGuard.finish(address, failed);
        }
        Map<String, Object> out = new HashMap<>();
        out.put("accepted", result.accepted());
        out.put("reason", result.reason());
        out.put("judgeId", result.accepted() ? result.judgeId() : "");
        String ownTeam = "";
        String serverKey = "";
        if (result.accepted()) { // the code found its space on the server: the page keeps it for every later call
            Optional<GatewaySpaces.Space> space = spaces.get(result.spaceId());
            RecordView.Reviewer reviewer = space.map(s -> s.record().fresh().reviewers().get(result.judgeId())).orElse(null);
            ownTeam = reviewer == null ? "" : reviewer.ownTeam();
            serverKey = server.round(result.spaceId()).serverPublicKey();
        }
        out.put("spaceId", result.accepted() ? result.spaceId() : "");
        out.put("ownTeam", ownTeam);
        out.put("serverPublicKey", serverKey);
        return ok(WebJson.write(out));
    }

    private Answer challenge(Map<String, Object> body) {
        if (!body.isEmpty()) {
            throw new WebInput.Refused("send an empty object");
        }
        Optional<String> challenge = challenges.issue();
        if (challenge.isEmpty()) {
            return error(503, "the gateway is busy; try again in a moment");
        }
        return ok(WebJson.write(Map.of("challenge", challenge.get(), "validSeconds", Challenges.VALID_NANOS / 1_000_000_000L)));
    }

    private Answer feedback(WebInput.FeedbackRequest request, GatewaySpaces.Space space) throws ServerLink.Unavailable {
        RoundView view = server.round(space.id());
        Predicate<String> closed = roundId -> !roundId.equals(view.roundId()) || !view.open();
        FeedbackAccess.Answer answer = FeedbackAccess.read(request, space.record().snapshot(), challenges, closed);
        if (!answer.ok()) {
            return error(403, answer.reason());
        }
        return ok(WebJson.write(Map.of("teamId", answer.teamId(), "evaluations", answer.evaluations(), "digests", answer.digests())));
    }

    private Answer recordPage(Map<String, List<String>> query, GatewaySpaces.Space space) {
        for (String name : query.keySet()) {
            if (!Set.of("from", "limit", "space").contains(name) || query.get(name).size() != 1) {
                throw new WebInput.Refused("use from, limit and space, each at most once");
            }
        }
        long from = WebInput.after(first(query, "from"));
        long limit = query.containsKey("limit") ? WebInput.after(first(query, "limit")) : RECORD_PAGE_MAX;
        if (limit < 1 || limit > RECORD_PAGE_MAX) {
            throw new WebInput.Refused("limit must be from 1 to " + RECORD_PAGE_MAX);
        }
        RecordView.Snapshot snapshot = space.record().snapshot();
        List<Map<String, Object>> entries = new ArrayList<>();
        int total = snapshot.links().size();
        for (long i = from; i < Math.min(total, from + limit); i++) {
            entries.add(PublicRecord.of(snapshot.links().get((int) i)));
        }
        return ok(WebJson.write(Map.of("total", total, "from", from, "entries", entries)));
    }

    private static String first(Map<String, List<String>> query, String name) {
        List<String> values = query.get(name);
        return values == null ? null : values.get(0);
    }

    // ------------------------------------------------------------------ answers

    static Map<String, Object> roundMap(RoundView v) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("roundId", v.roundId());
        m.put("open", v.open());
        m.put("remainingMillis", v.remainingMillis());
        m.put("nonce", v.nonce());
        m.put("serverPublicKey", v.serverPublicKey());
        List<Map<String, Object>> teams = new ArrayList<>();
        for (TeamView t : v.teams()) {
            teams.add(Map.of("id", t.id(), "name", t.name()));
        }
        m.put("teams", teams);
        m.put("grid", v.grid() == null ? Map.of() : gridMap(v.grid()));
        return m;
    }

    static Map<String, Object> gridMap(Grid g) {
        List<Map<String, Object>> criteria = new ArrayList<>();
        for (Criterion c : g.criteria()) {
            criteria.add(Map.of("id", c.id(), "label", c.label(), "labelFr", c.labelFr(), "maxTenths", c.maxTenths(),
                    "stepTenths", c.stepTenths()));
        }
        List<Map<String, Object>> bonus = new ArrayList<>();
        for (BonusItem b : g.bonusItems()) {
            bonus.add(Map.of("id", b.id(), "label", b.label(), "labelFr", b.labelFr()));
        }
        List<Map<String, Object>> system = new ArrayList<>();
        for (SystemItem s : g.systemItems()) {
            system.add(Map.of("id", s.id(), "label", s.label(), "labelFr", s.labelFr(), "maxTenths", s.maxTenths()));
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", g.id());
        m.put("title", g.title());
        m.put("mode", g.mode());
        m.put("criteria", criteria);
        m.put("bonusItems", bonus);
        m.put("bonusMaxTenths", g.bonusMaxTenths());
        m.put("bonusTenthsPerItem", g.bonusTenthsPerItem());
        m.put("systemItems", system);
        m.put("commentWhenExtreme", g.commentWhenExtreme());
        m.put("finalCommentRequired", g.finalCommentRequired());
        m.put("maxTotalTenths", g.maxTotalTenths());
        return m;
    }

    static Map<String, Object> receipt(Receipt r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("scoreId", r.scoreId());
        m.put("accepted", r.accepted());
        m.put("reason", r.reason());
        m.put("position", r.position());
        m.put("recordHash", r.recordHash());
        m.put("serverSignature", Base64.getEncoder().encodeToString(r.serverSignature()));
        return m;
    }

    private static Answer ok(String json) {
        return new Answer(200, json, Map.of());
    }

    static Answer error(int status, String message) {
        return new Answer(status, WebJson.write(Map.of("error", message)), Map.of());
    }

    private Answer withHeaders(Answer a, String origin) {
        Map<String, String> headers = new LinkedHashMap<>(SecurityHeaders.api());
        headers.putAll(cors.headers(origin));
        headers.putAll(a.headers());
        return new Answer(a.status(), a.json(), headers);
    }
}
