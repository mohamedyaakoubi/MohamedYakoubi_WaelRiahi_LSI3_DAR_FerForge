package tn.fss.ferforge.server.anchor;

/** Sends one message to the anchor topic (the Hedera testnet in production). */
@FunctionalInterface
public interface AnchorSender {

    /** Sends the message as one ledger message and returns its sequence number on the topic. */
    long send(byte[] message) throws Exception;
}
