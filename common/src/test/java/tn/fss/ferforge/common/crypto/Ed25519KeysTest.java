package tn.fss.ferforge.common.crypto;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** Threat model T2: only the holder of a judge's private key can produce that judge's signature. */
class Ed25519KeysTest {

    private static final byte[] MESSAGE = "score R1 team-A 75".getBytes(StandardCharsets.UTF_8);

    @Test
    void aSignatureVerifiesWithTheMatchingPublicKey() {
        var keys = Ed25519Keys.generate();
        byte[] signature = Ed25519Keys.sign(keys.getPrivate(), MESSAGE);
        assertTrue(Ed25519Keys.verify(Ed25519Keys.encodePublic(keys.getPublic()), MESSAGE, signature));
    }

    @Test
    void aChangedMessageFailsVerification() {
        var keys = Ed25519Keys.generate();
        byte[] signature = Ed25519Keys.sign(keys.getPrivate(), MESSAGE);
        byte[] changed = "score R1 team-A 95".getBytes(StandardCharsets.UTF_8);
        assertFalse(Ed25519Keys.verify(Ed25519Keys.encodePublic(keys.getPublic()), changed, signature));
    }

    @Test
    void anotherKeyFailsVerification() {
        var judge = Ed25519Keys.generate();
        var stranger = Ed25519Keys.generate();
        byte[] signature = Ed25519Keys.sign(stranger.getPrivate(), MESSAGE);
        assertFalse(Ed25519Keys.verify(Ed25519Keys.encodePublic(judge.getPublic()), MESSAGE, signature));
    }

    @Test
    void garbageInputsAreRejectedNotThrown() {
        assertFalse(Ed25519Keys.verify("not-base64!!", MESSAGE, new byte[64]));
        var keys = Ed25519Keys.generate();
        assertFalse(Ed25519Keys.verify(Ed25519Keys.encodePublic(keys.getPublic()), MESSAGE, new byte[3]));
    }

    @Test
    void privateKeysRoundTripThroughTheirEncoding() {
        var keys = Ed25519Keys.generate();
        var restored = Ed25519Keys.decodePrivate(Ed25519Keys.encodePrivate(keys.getPrivate()));
        byte[] signature = Ed25519Keys.sign(restored, MESSAGE);
        assertTrue(Ed25519Keys.verify(Ed25519Keys.encodePublic(keys.getPublic()), MESSAGE, signature));
    }

    @Test
    void fingerprintsAreHexSha256() {
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
                Fingerprints.sha256Hex(new byte[0]));
    }
}
