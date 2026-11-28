package tn.fss.ferforge.server.core;

import java.security.KeyPair;
import tn.fss.ferforge.common.crypto.Ed25519Keys;
import tn.fss.ferforge.common.dto.SignedCommand;
import tn.fss.ferforge.common.score.CommandPayload;

/** Signs a command whose arguments are any text, valid JSON or not, to test the server's refusals. */
final class CommandPayloadForTests {

    private CommandPayloadForTests() {}

    static SignedCommand signRaw(KeyPair organizer, String name, String argsText, long seq) {
        return new SignedCommand(name, argsText, seq,
                Ed25519Keys.sign(organizer.getPrivate(), CommandPayload.signedBytes(name, argsText, seq)));
    }
}
