package tn.fss.ferforge.server.anchor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.hedera.hashgraph.sdk.PrivateKey;
import com.hedera.hashgraph.sdk.TopicCreateTransaction;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** F11 and threat model T49: the anchor topic has a submit key and no admin key, so nobody can change it. */
class AnchorTopicTest {

    @Test
    void theTopicHasOurSubmitKeyAndNoAdminKey() {
        PrivateKey submit = PrivateKey.generateED25519();
        TopicCreateTransaction creation = AnchorTopicCli.topicCreation(submit);
        assertNull(creation.getAdminKey(), "an admin key could change or delete the topic");
        assertEquals(submit.getPublicKey(), creation.getSubmitKey());
        assertTrue(AnchorTopicCli.MEMO.getBytes(StandardCharsets.UTF_8).length <= 100, "the network takes at most 100 bytes of memo");
    }
}
