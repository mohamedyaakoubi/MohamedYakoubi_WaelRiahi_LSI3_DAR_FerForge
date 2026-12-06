package tn.fss.ferforge.audit;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import tn.fss.ferforge.common.json.CanonicalJson;

/**
 * Reads the anchor topic from the Hedera TESTNET mirror node, a public read-only service (design F11;
 * ASVS v5.0.0-13.2.4: the audit talks to this one host only). Messages are read from number 1
 * ({@code gte:1}; {@code gt:0} returned nothing on the real node), page by page through
 * {@code links.next}, which already starts with {@code /api/v1}.
 */
public final class MirrorNode {

    public static final String TESTNET = "https://testnet.mirrornode.hedera.com";
    private static final Pattern TOPIC = Pattern.compile("\\d{1,10}\\.\\d{1,10}\\.\\d{1,12}");
    private static final int MAX_PAGES = 1_000;

    /** Answers GET on a path of the mirror node with the body of a 200 answer. */
    @FunctionalInterface
    public interface Fetcher {
        String get(String path) throws Exception;
    }

    /** The mirror node has no such topic (a 404). */
    public static final class NotFound extends Exception {
        public NotFound() {
            super("the mirror node has no such topic");
        }
    }

    private final Fetcher fetcher;

    public MirrorNode(Fetcher fetcher) {
        this.fetcher = fetcher;
    }

    /** The testnet mirror node over HTTPS, with short time limits and a retry for 429 and 5xx answers. */
    public static MirrorNode testnet() {
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
        return new MirrorNode(path -> {
            for (int attempt = 1; ; attempt++) {
                HttpRequest request = HttpRequest.newBuilder(URI.create(TESTNET + path)).timeout(Duration.ofSeconds(20)).GET().build();
                HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
                int status = response.statusCode();
                if (status == 200) {
                    return response.body();
                }
                if (status == 404) {
                    throw new NotFound();
                }
                if ((status == 429 || status >= 500) && attempt < 3) {
                    Thread.sleep(5_000L * attempt);
                    continue;
                }
                throw new java.io.IOException("the mirror node answered " + status);
            }
        });
    }

    public AnchorAudit.Topic topic(String topicId) throws Exception {
        Map<String, Object> t = CanonicalJson.read(fetcher.get("/api/v1/topics/" + checked(topicId)));
        return new AnchorAudit.Topic(t.get("admin_key") != null, t.get("submit_key") != null, Boolean.TRUE.equals(t.get("deleted")));
    }

    @SuppressWarnings("unchecked")
    public List<AnchorAudit.LedgerMessage> messages(String topicId) throws Exception {
        List<AnchorAudit.LedgerMessage> messages = new ArrayList<>();
        String path = "/api/v1/topics/" + checked(topicId) + "/messages?sequencenumber=gte:1&limit=100&order=asc";
        for (int page = 0; path != null && page < MAX_PAGES; page++) {
            Map<String, Object> answer = CanonicalJson.read(fetcher.get(path));
            for (Map<String, Object> m : (List<Map<String, Object>>) answer.get("messages")) {
                messages.add(new AnchorAudit.LedgerMessage(((Number) m.get("sequence_number")).longValue(),
                        (String) m.get("consensus_timestamp"), Base64.getDecoder().decode((String) m.get("message"))));
            }
            Object links = answer.get("links");
            Object next = links instanceof Map<?, ?> l ? l.get("next") : null;
            path = next instanceof String s && s.startsWith("/api/v1/topics/" + topicId + "/messages") ? s : null;
        }
        return messages;
    }

    private static String checked(String topicId) {
        if (topicId == null || !TOPIC.matcher(topicId).matches()) {
            throw new IllegalArgumentException("a topic id looks like 0.0.1234");
        }
        return topicId;
    }
}
