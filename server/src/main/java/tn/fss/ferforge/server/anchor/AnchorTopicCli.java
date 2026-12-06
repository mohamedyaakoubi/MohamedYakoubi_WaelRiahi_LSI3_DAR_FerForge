package tn.fss.ferforge.server.anchor;

import com.hedera.hashgraph.sdk.AccountId;
import com.hedera.hashgraph.sdk.Client;
import com.hedera.hashgraph.sdk.PrivateKey;
import com.hedera.hashgraph.sdk.TopicCreateTransaction;
import com.hedera.hashgraph.sdk.TopicId;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import tn.fss.ferforge.common.security.OwnerOnlyFiles;

/**
 * Creates the anchor topic once, on the Hedera TESTNET (design F11; threat model T49): no admin key,
 * so nobody, the organizer included, can change or delete it; one submit key, made here and written
 * to an owner-only file, so only the holder can post anchors. Prints the topic id and the start of
 * the public key, never a private key.
 *
 * <p>{@code FERFORGE_HEDERA_OPERATOR_ID=... FERFORGE_HEDERA_OPERATOR_KEY=... java -cp ferforge-server.jar
 * tn.fss.ferforge.server.anchor.AnchorTopicCli SUBMIT-KEY-FILE}
 */
public final class AnchorTopicCli {

    static final String MEMO = "Fer forge: record anchors (testnet)";

    private AnchorTopicCli() {}

    public static void main(String[] args) throws Exception {
        String operatorId = System.getenv("FERFORGE_HEDERA_OPERATOR_ID");
        String operatorKey = System.getenv("FERFORGE_HEDERA_OPERATOR_KEY");
        if (args.length != 1 || operatorId == null || operatorKey == null) {
            System.err.println("usage: FERFORGE_HEDERA_OPERATOR_ID=... FERFORGE_HEDERA_OPERATOR_KEY=... "
                    + "java -cp ferforge-server.jar tn.fss.ferforge.server.anchor.AnchorTopicCli SUBMIT-KEY-FILE");
            System.exit(2);
        }
        Path keyFile = Path.of(args[0]);
        if (Files.exists(keyFile)) {
            System.err.println("the submit key file exists already: nothing created");
            System.exit(1);
        }
        PrivateKey submitKey = PrivateKey.generateED25519();
        try (Client client = Client.forTestnet()) {
            client.setOperator(AccountId.fromString(operatorId.strip()), HederaKeys.load(operatorKey, "the operator key"));
            TopicId topic = topicCreation(submitKey).execute(client).getReceipt(client).topicId;
            OwnerOnlyFiles.write(keyFile, submitKey.toStringDER().getBytes(StandardCharsets.US_ASCII));
            System.out.println("anchor topic " + topic + " created on testnet, no admin key, submit key "
                    + HederaKeys.describe(submitKey) + " (private half in " + keyFile.getFileName() + ")");
        }
    }

    /** The topic's creation: a submit key, a memo, and no admin key (the SDK sets none unless asked). */
    static TopicCreateTransaction topicCreation(PrivateKey submitKey) {
        return new TopicCreateTransaction().setSubmitKey(submitKey.getPublicKey()).setTopicMemo(MEMO);
    }
}
