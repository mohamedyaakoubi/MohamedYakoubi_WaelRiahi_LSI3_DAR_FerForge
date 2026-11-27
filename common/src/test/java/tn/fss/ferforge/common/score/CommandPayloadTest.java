package tn.fss.ferforge.common.score;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.security.KeyPair;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tn.fss.ferforge.common.crypto.Ed25519Keys;
import tn.fss.ferforge.common.dto.SignedCommand;

/** Threat model T15 and T24: an organizer command is bound to its name, its arguments and its number. */
class CommandPayloadTest {

    private final KeyPair organizer = Ed25519Keys.generate();
    private final String organizerKey = Ed25519Keys.encodePublic(organizer.getPublic());

    @Test
    void aCommandSignedByTheOrganizerVerifies() {
        SignedCommand c = CommandPayload.sign(organizer.getPrivate(), "close-round", Map.of("roundId", "R1"), 7);
        assertTrue(CommandPayload.verify(c, organizerKey));
    }

    @Test
    void changedArgumentsNameOrNumberBreakTheSignature() {
        SignedCommand c = CommandPayload.sign(organizer.getPrivate(), "extend-round",
                Map.of("roundId", "R1", "extraSeconds", 60, "reason", "network cut"), 7);
        assertFalse(CommandPayload.verify(new SignedCommand(c.name(), c.argsJson().replace("60", "6000"), c.seq(),
                c.signature()), organizerKey));
        assertFalse(CommandPayload.verify(new SignedCommand("close-round", c.argsJson(), c.seq(), c.signature()),
                organizerKey));
        assertFalse(CommandPayload.verify(new SignedCommand(c.name(), c.argsJson(), 8, c.signature()), organizerKey));
    }

    @Test
    void aCommandSignedByAnotherKeyDoesNotVerify() {
        SignedCommand c = CommandPayload.sign(Ed25519Keys.generate().getPrivate(), "status", Map.of(), 1);
        assertFalse(CommandPayload.verify(c, organizerKey));
        assertFalse(CommandPayload.verify(new SignedCommand(null, "{}", 1, new byte[64]), organizerKey));
    }
}
