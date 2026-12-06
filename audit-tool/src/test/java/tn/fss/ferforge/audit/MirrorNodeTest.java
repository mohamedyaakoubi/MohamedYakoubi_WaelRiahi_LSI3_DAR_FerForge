package tn.fss.ferforge.audit;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * F11: reading the anchor topic from the Hedera mirror node. The shapes come from one real request
 * to each endpoint on the testnet mirror node (2026-12-06): topic fields admin_key, submit_key
 * {_type, key}, deleted; messages with sequence_number, consensus_timestamp and base64 message;
 * links.next as a path that already starts with /api/v1.
 */
class MirrorNodeTest {

    private final Map<String, String> answers = new HashMap<>();
    private final List<String> asked = new ArrayList<>();
    private final MirrorNode mirror = new MirrorNode(path -> {
        asked.add(path);
        String body = answers.get(path);
        if (body == null) {
            throw new MirrorNode.NotFound();
        }
        return body;
    });

    private static String message(long seq, String text) {
        return "{\"sequence_number\":" + seq + ",\"consensus_timestamp\":\"1765000000.00000000" + seq + "\",\"message\":\""
                + Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8)) + "\",\"topic_id\":\"0.0.77\"}";
    }

    @Test
    void theTopicsKeysAreRead() throws Exception {
        answers.put("/api/v1/topics/0.0.77", "{\"admin_key\":null,\"submit_key\":{\"_type\":\"ED25519\",\"key\":\"ab\"},"
                + "\"deleted\":false,\"topic_id\":\"0.0.77\"}");
        assertEquals(new AnchorAudit.Topic(false, true, false), mirror.topic("0.0.77"));
        answers.put("/api/v1/topics/0.0.78", "{\"admin_key\":{\"_type\":\"ED25519\",\"key\":\"cd\"},\"submit_key\":null,\"deleted\":true}");
        assertEquals(new AnchorAudit.Topic(true, false, true), mirror.topic("0.0.78"));
    }

    @Test
    void everyPageIsReadFollowingLinksNextFromMessageOne() throws Exception {
        String first = "/api/v1/topics/0.0.77/messages?sequencenumber=gte:1&limit=100&order=asc";
        String second = "/api/v1/topics/0.0.77/messages?sequencenumber=gt:2&limit=100&order=asc";
        answers.put(first, "{\"messages\":[" + message(1, "one") + "," + message(2, "two") + "],\"links\":{\"next\":\"" + second + "\"}}");
        answers.put(second, "{\"messages\":[" + message(3, "three") + "],\"links\":{\"next\":null}}");
        List<AnchorAudit.LedgerMessage> messages = mirror.messages("0.0.77");
        assertEquals(List.of(first, second), asked, "gte:1 (gt:0 returned nothing on the real node), then links.next as given");
        assertEquals(3, messages.size());
        assertEquals(3, messages.get(2).sequence());
        assertEquals("1765000000.000000003", messages.get(2).consensusTime());
        assertArrayEquals("three".getBytes(StandardCharsets.UTF_8), messages.get(2).bytes());
    }

    @Test
    void aTopicThatLinksOnForeverIsReadForAtMostAThousandPages() throws Exception {
        int[] pages = {0};
        MirrorNode endless = new MirrorNode(path -> {
            pages[0]++;
            return "{\"messages\":[],\"links\":{\"next\":\"/api/v1/topics/0.0.77/messages?sequencenumber=gt:" + pages[0] + "\"}}";
        });
        assertEquals(List.of(), endless.messages("0.0.77"));
        assertEquals(1_000, pages[0]);
    }

    @Test
    void aNextLinkToAnotherTopicIsNotFollowed() throws Exception {
        String first = "/api/v1/topics/0.0.77/messages?sequencenumber=gte:1&limit=100&order=asc";
        answers.put(first, "{\"messages\":[" + message(1, "one") + "],\"links\":{\"next\":\"/api/v1/topics/0.0.99/messages\"}}");
        assertEquals(1, mirror.messages("0.0.77").size());
        assertEquals(List.of(first), asked);
    }

    @Test
    void anUnknownTopicIsSaidPlainly() {
        MirrorNode.NotFound e = assertThrows(MirrorNode.NotFound.class, () -> mirror.topic("0.0.404"));
        assertEquals("the mirror node has no such topic", e.getMessage());
    }

    @Test
    void onlyATopicIdIsEverPutInThePath() {
        for (String bad : new String[] {"0.0.77/../../accounts", "0.0.x", "1.2", "", "0.0.77?limit=1"}) {
            assertThrows(IllegalArgumentException.class, () -> mirror.topic(bad));
            assertThrows(IllegalArgumentException.class, () -> mirror.messages(bad));
        }
        assertFalse(asked.stream().anyMatch(p -> p.contains("..")));
    }
}
