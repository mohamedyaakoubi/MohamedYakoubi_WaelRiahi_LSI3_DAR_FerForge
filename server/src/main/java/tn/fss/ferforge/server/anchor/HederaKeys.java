package tn.fss.ferforge.server.anchor;

import com.hedera.hashgraph.sdk.PrivateKey;

/**
 * Loads Hedera private keys (design section 11; threat model T52). Only the DER form is accepted,
 * because it carries the key's type: a raw key would be read as Ed25519 and an ECDSA account would
 * sign with the wrong scheme. The SDK's {@code PrivateKey.toString()} returns the whole key
 * (hiero-sdk-java 2.79.0, PrivateKey.java), so a key is never put into text: errors name what was
 * wrong, never the input, and carry no cause.
 */
public final class HederaKeys {

    private HederaKeys() {}

    public static PrivateKey load(String der, String what) {
        boolean bad = false;
        PrivateKey key = null;
        try {
            key = PrivateKey.fromStringDER(der.strip());
        } catch (RuntimeException e) {
            bad = true;
        }
        if (bad || key == null) {
            throw new IllegalArgumentException(what + " is not a DER private key"); // outside the catch: no cause
        }
        return key;
    }

    /** The key's type and the start of its public half, safe to print. */
    public static String describe(PrivateKey key) {
        String publicHex = key.getPublicKey().toStringRaw();
        return (key.isECDSA() ? "ECDSA secp256k1" : "Ed25519") + " key, public " + publicHex.substring(0, 12) + "...";
    }
}
