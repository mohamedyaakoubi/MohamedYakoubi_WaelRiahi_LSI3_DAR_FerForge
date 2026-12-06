package tn.fss.ferforge.gateway;

import java.net.InetAddress;
import java.util.HexFormat;
import java.util.Set;

/**
 * The client's address, used for rate limits (threat model T69; ASVS v5.0.0-4.1.3, 15.3.4). Behind
 * the TLS proxy every connection comes from the proxy, which adds the real address as the last
 * value of {@code X-Forwarded-For}. That value is used only when the connection comes from a listed
 * proxy; anyone else could write the header themselves, so for them it is ignored. The value must
 * be an IP address literal (never a name to look up). An IPv6 address counts by its /64 network,
 * because one machine can use every address of its /64.
 */
final class ClientAddress {

    static final int MAX_HEADER = 1_024;

    private ClientAddress() {}

    static String of(String peer, String forwardedFor, Set<String> trustedProxies) {
        if (forwardedFor == null || forwardedFor.isEmpty() || forwardedFor.length() > MAX_HEADER
                || !trustedProxies.contains(peer)) {
            return network(peer);
        }
        String last = forwardedFor.substring(forwardedFor.lastIndexOf(',') + 1).strip();
        return network(isIpLiteral(last) ? last : peer);
    }

    private static String network(String address) {
        if (address == null || address.indexOf(':') < 0 || !isIpLiteral(address)) {
            return address;
        }
        byte[] bytes = InetAddress.ofLiteral(address).getAddress();
        // an IPv4 address written as IPv6 (::ffff:1.2.3.4) comes back as its 4 bytes
        return bytes.length == 4 ? InetAddress.ofLiteral(address).getHostAddress()
                : HexFormat.ofDelimiter(":").formatHex(bytes, 0, 8) + "/64";
    }

    static boolean isIpLiteral(String text) {
        if (text.isEmpty() || text.length() > 45 || !text.chars().allMatch(c -> Character.digit(c, 16) >= 0 || c == '.' || c == ':')) {
            return false;
        }
        try {
            InetAddress.ofLiteral(text);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
