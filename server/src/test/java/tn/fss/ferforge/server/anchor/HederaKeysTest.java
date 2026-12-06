package tn.fss.ferforge.server.anchor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.hedera.hashgraph.sdk.PrivateKey;
import org.junit.jupiter.api.Test;

/** Threat model T52 and design section 11: ledger keys load by their DER type and never show in a message. */
class HederaKeysTest {

    @Test
    void aDerKeyLoadsWithItsOwnTypeEcdsaOrEd25519() {
        PrivateKey ecdsa = PrivateKey.generateECDSA();
        PrivateKey ed25519 = PrivateKey.generateED25519();
        assertTrue(HederaKeys.load(ecdsa.toStringDER(), "the operator key").isECDSA());
        assertTrue(HederaKeys.load(ed25519.toStringDER(), "the submit key").isED25519());
        assertEquals(ecdsa.getPublicKey(), HederaKeys.load(" " + ecdsa.toStringDER() + "\n", "k").getPublicKey());
    }

    @Test
    void aWrongKeyIsRefusedWithoutItsTextAndWithoutACause() {
        String canary = "30" + "canary-not-a-key-" + "77aa";
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> HederaKeys.load(canary, "the operator key"));
        assertEquals("the operator key is not a DER private key", e.getMessage());
        assertNull(e.getCause(), "a chained cause could carry the text");
        assertThrows(IllegalArgumentException.class, () -> HederaKeys.load("", "k"));
        assertThrows(IllegalArgumentException.class, () -> HederaKeys.load(null, "k"));
    }

    @Test
    void theSdkStillPrintsTheWholeKeyInToStringSoKeysAreNeverPutInText() {
        PrivateKey key = PrivateKey.generateED25519();
        assertEquals(key.toStringDER(), key.toString(), "if this fails, the SDK stopped leaking: the rule can be relaxed");
        assertFalse(HederaKeys.describe(key).contains(key.toStringRaw()));
        assertTrue(HederaKeys.describe(key).startsWith("Ed25519 key, public " + key.getPublicKey().toStringRaw().substring(0, 12)));
        assertTrue(HederaKeys.describe(PrivateKey.generateECDSA()).startsWith("ECDSA secp256k1 key, public "));
    }
}
