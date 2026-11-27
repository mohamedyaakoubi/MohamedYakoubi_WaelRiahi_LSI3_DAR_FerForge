package tn.fss.ferforge.common.score;

import java.security.PrivateKey;
import java.util.Map;
import tn.fss.ferforge.common.crypto.Ed25519Keys;
import tn.fss.ferforge.common.dto.SignedCommand;
import tn.fss.ferforge.common.json.CanonicalJson;

/**
 * What the organizer signs for a command (threat model T15 and T24): the command's name, its
 * arguments exactly as sent (a JSON text), and its sequence number. The server verifies the
 * signature with the organizer's key and accepts a sequence number only once.
 */
public final class CommandPayload {

    private CommandPayload() {}

    public static byte[] signedBytes(String name, String argsJson, long seq) {
        return CanonicalJson.bytes(Map.of("command", name, "args", argsJson, "seq", seq));
    }

    public static SignedCommand sign(PrivateKey organizerKey, String name, Map<String, Object> args, long seq) {
        String argsJson = CanonicalJson.write(args);
        return new SignedCommand(name, argsJson, seq, Ed25519Keys.sign(organizerKey, signedBytes(name, argsJson, seq)));
    }

    public static boolean verify(SignedCommand command, String organizerPublicKeyBase64) {
        try {
            return Ed25519Keys.verify(organizerPublicKeyBase64, signedBytes(command.name(), command.argsJson(), command.seq()),
                    command.signature());
        } catch (RuntimeException e) {
            return false;
        }
    }
}
