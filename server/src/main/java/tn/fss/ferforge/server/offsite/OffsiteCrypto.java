package tn.fss.ferforge.server.offsite;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Encrypts each line of the off-site copy before it leaves the server, so the database's owner (and
 * anyone with its password) holds only unreadable bytes (design N3, N7; ASVS v5.0.0-14.2.4, 11.3.2).
 *
 * <p>AES-256-GCM, with the line's place as associated data: the event name and the record position,
 * or the event name and the score id. A line moved, swapped or copied to another event fails to
 * decrypt instead of passing for another. The nonce is derived from the key, the place and the line
 * (a synthetic IV, as in RFC 5297): the same line in the same place always gives the same bytes, so the
 * copy's check "already there with the same content" still works, and two different lines never share
 * a nonce. The two working keys come from the one secret by HMAC-SHA256 with different labels.
 * Encrypted lines start with {@value #PREFIX}; a line without it was written before the copy was
 * encrypted and is read as it is.
 */
public final class OffsiteCrypto {

    public static final String PREFIX = "enc1:";
    static final int KEY_BYTES = 32;
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;

    private final SecretKeySpec cipherKey;
    private final SecretKeySpec nonceKey;
    private final String event;

    /** {@code secret} is 32 random bytes; {@code event} names the rows (the event, or the event and the space). */
    public OffsiteCrypto(byte[] secret, String event) {
        if (secret == null || secret.length != KEY_BYTES) {
            throw new IllegalArgumentException("the off-site key must be 32 bytes");
        }
        this.cipherKey = new SecretKeySpec(hmac(secret, "ferforge offsite cipher"), "AES");
        this.nonceKey = new SecretKeySpec(hmac(secret, "ferforge offsite nonce"), "HmacSHA256");
        this.event = event;
    }

    /** The key from its Base64 text (FERFORGE_OFFSITE_KEY); the message never repeats the text. */
    public static byte[] parseKey(String base64) {
        byte[] key;
        try {
            key = Base64.getDecoder().decode(base64.strip());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("FERFORGE_OFFSITE_KEY is not Base64");
        }
        if (key.length != KEY_BYTES) {
            throw new IllegalArgumentException("FERFORGE_OFFSITE_KEY must hold 32 bytes");
        }
        return key;
    }

    public String record(long position, String line) {
        return seal("record|" + event + "|" + position, line);
    }

    public String comment(String scoreId, String line) {
        return seal("comment|" + event + "|" + scoreId, line);
    }

    public String openRecord(long position, String stored) {
        return open("record|" + event + "|" + position, stored);
    }

    public String openComment(String scoreId, String stored) {
        return open("comment|" + event + "|" + scoreId, stored);
    }

    /** Whether a stored line is encrypted (written by this class). */
    public static boolean sealed(String stored) {
        return stored != null && stored.startsWith(PREFIX);
    }

    private String seal(String place, String line) {
        try {
            byte[] aad = place.getBytes(StandardCharsets.UTF_8);
            byte[] plain = line.getBytes(StandardCharsets.UTF_8);
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(nonceKey);
            mac.update(aad);
            mac.update((byte) 0);
            byte[] nonce = Arrays.copyOf(mac.doFinal(plain), NONCE_BYTES);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, cipherKey, new GCMParameterSpec(TAG_BITS, nonce));
            cipher.updateAAD(aad);
            byte[] sealed = cipher.doFinal(plain);
            byte[] out = new byte[NONCE_BYTES + sealed.length];
            System.arraycopy(nonce, 0, out, 0, NONCE_BYTES);
            System.arraycopy(sealed, 0, out, NONCE_BYTES, sealed.length);
            return PREFIX + Base64.getEncoder().encodeToString(out);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("the off-site line could not be encrypted", e);
        }
    }

    private String open(String place, String stored) {
        if (!sealed(stored)) {
            return stored; // written before the copy was encrypted
        }
        try {
            byte[] in = Base64.getDecoder().decode(stored.substring(PREFIX.length()));
            if (in.length < NONCE_BYTES + TAG_BITS / 8) {
                throw new IllegalStateException("an off-site line is too short to be encrypted");
            }
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, cipherKey, new GCMParameterSpec(TAG_BITS, in, 0, NONCE_BYTES));
            cipher.updateAAD(place.getBytes(StandardCharsets.UTF_8));
            return new String(cipher.doFinal(in, NONCE_BYTES, in.length - NONCE_BYTES), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            // a wrong key, a changed byte, or a line moved to another place
            throw new IllegalStateException("an off-site line does not decrypt with this key in this place");
        }
    }

    private static byte[] hmac(byte[] key, String label) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(label.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA256 is missing from this Java", e);
        }
    }
}
