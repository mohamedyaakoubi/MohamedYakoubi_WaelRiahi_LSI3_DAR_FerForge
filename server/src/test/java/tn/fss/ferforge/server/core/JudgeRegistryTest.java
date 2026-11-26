package tn.fss.ferforge.server.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;
import tn.fss.ferforge.common.crypto.Ed25519Keys;

/** F2 and threat model T3: an enrollment code binds one key to one judge, once. */
class JudgeRegistryTest {

    private final JudgeRegistry registry = new JudgeRegistry(Map.of("CODE-1", "judge-1"));

    @Test
    void aValidCodeBindsTheKey() {
        String key = Ed25519Keys.encodePublic(Ed25519Keys.generate().getPublic());
        var result = registry.enroll("CODE-1", key, "Judge One");
        assertTrue(result.accepted());
        assertEquals("judge-1", result.judgeId());
        assertEquals(key, registry.publicKeyOf("judge-1").orElseThrow());
    }

    @Test
    void aCodeWorksOnlyOnce() {
        registry.enroll("CODE-1", Ed25519Keys.encodePublic(Ed25519Keys.generate().getPublic()), "Judge One");
        var second = registry.enroll("CODE-1", Ed25519Keys.encodePublic(Ed25519Keys.generate().getPublic()), "Attacker");
        assertFalse(second.accepted());
        assertEquals("unknown or used code", second.reason());
    }

    @Test
    void missingValuesAreRefusedCleanlyAndTheCodeStaysUsable() {
        // RMI delivers nulls as they are: they must give a refusal, not an exception on the server
        assertEquals("unknown or used code", registry.enroll(null, "x", "Judge One").reason());
        assertEquals("invalid public key", registry.enroll("CODE-1", null, "Judge One").reason());
        assertTrue(registry.enroll("CODE-1", Ed25519Keys.encodePublic(Ed25519Keys.generate().getPublic()), "Judge One").accepted());
    }

    @Test
    void anInvalidKeyIsRefusedAndTheCodeStaysUsable() {
        var bad = registry.enroll("CODE-1", "not-a-key", "Judge One");
        assertFalse(bad.accepted());
        assertEquals("invalid public key", bad.reason());
        assertTrue(registry.enroll("CODE-1", Ed25519Keys.encodePublic(Ed25519Keys.generate().getPublic()), "Judge One").accepted());
    }
}
