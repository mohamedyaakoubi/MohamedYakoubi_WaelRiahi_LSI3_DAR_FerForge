package tn.fss.ferforge.server.anchor;

import com.hedera.hashgraph.sdk.AccountId;
import com.hedera.hashgraph.sdk.Client;
import com.hedera.hashgraph.sdk.PrivateKey;
import com.hedera.hashgraph.sdk.TopicId;
import com.hedera.hashgraph.sdk.TopicMessageSubmitTransaction;
import com.hedera.hashgraph.sdk.TransactionReceipt;
import tn.fss.ferforge.common.record.Anchor;

/**
 * Sends anchors to the topic on the Hedera TESTNET only (constraint 9: never mainnet). Each message
 * is one ledger message ({@code setMaxChunks(1)}: the SDK would otherwise split anything over 1024
 * bytes without a word) and is signed with the topic's submit key; the operator account pays.
 */
public final class HederaAnchorSender implements AnchorSender, AutoCloseable {

    private final Client client;
    private final TopicId topic;
    private final PrivateKey submitKey;

    private HederaAnchorSender(Client client, TopicId topic, PrivateKey submitKey) {
        this.client = client;
        this.topic = topic;
        this.submitKey = submitKey;
    }

    public static HederaAnchorSender testnet(String operatorId, String operatorKeyDer, String topicId, String submitKeyDer) {
        PrivateKey operatorKey = HederaKeys.load(operatorKeyDer, "the operator key");
        PrivateKey submitKey = HederaKeys.load(submitKeyDer, "the topic's submit key");
        Client client = Client.forTestnet();
        client.setOperator(AccountId.fromString(operatorId.strip()), operatorKey);
        return new HederaAnchorSender(client, TopicId.fromString(topicId.strip()), submitKey);
    }

    @Override
    public long send(byte[] message) throws Exception {
        if (message.length > Anchor.MAX_BYTES) {
            throw new IllegalArgumentException("an anchor must fit in one ledger message");
        }
        TopicMessageSubmitTransaction transaction = new TopicMessageSubmitTransaction()
                .setTopicId(topic)
                .setMessage(message)
                .setMaxChunks(1)
                .freezeWith(client)
                .sign(submitKey);
        TransactionReceipt receipt = transaction.execute(client).getReceipt(client);
        return receipt.topicSequenceNumber;
    }

    @Override
    public void close() throws Exception {
        client.close();
    }
}
