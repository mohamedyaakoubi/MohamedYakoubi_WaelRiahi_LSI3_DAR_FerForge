package tn.fss.ferforge.gateway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;
import org.junit.jupiter.api.Test;

/** Whose address a limit counts (threat model T69). */
class ClientAddressTest {

    private static final Set<String> PROXY = Set.of("172.18.0.2");

    @Test
    void onlyAListedProxyIsBelieved() {
        assertEquals("9.9.9.9", ClientAddress.of("9.9.9.9", "1.1.1.1", PROXY));
        assertEquals("1.1.1.1", ClientAddress.of("172.18.0.2", "1.1.1.1", PROXY));
        assertEquals("172.18.0.2", ClientAddress.of("172.18.0.2", null, PROXY));
        assertEquals("172.18.0.2", ClientAddress.of("172.18.0.2", "", PROXY));
    }

    @Test
    void onlyTheLastValueCounts() {
        assertEquals("2.2.2.2", ClientAddress.of("172.18.0.2", "1.1.1.1, 2.2.2.2", PROXY), "the client wrote the first one");
        assertEquals("172.18.0.2", ClientAddress.of("172.18.0.2", "1.1.1.1, example.org", PROXY));
        assertEquals("172.18.0.2", ClientAddress.of("172.18.0.2", "1.1.1.1,", PROXY));
        String longest = " ".repeat(ClientAddress.MAX_HEADER - 7) + "1.1.1.1";
        assertEquals("1.1.1.1", ClientAddress.of("172.18.0.2", longest, PROXY));
        assertEquals("172.18.0.2", ClientAddress.of("172.18.0.2", " " + longest, PROXY));
    }

    @Test
    void ipv6CountsByItsNetwork() {
        String a = ClientAddress.of("2001:db8:1:2::1", null, PROXY);
        assertEquals(a, ClientAddress.of("2001:db8:1:2:ffff::9", null, PROXY));
        assertEquals(a, ClientAddress.of("172.18.0.2", "2001:db8:1:2::7", PROXY));
        assertNotEquals(a, ClientAddress.of("2001:db8:1:3::1", null, PROXY));
        assertEquals("1.2.3.4", ClientAddress.of("::ffff:1.2.3.4", null, PROXY));
    }

    @Test
    void literalsOnly() {
        assertTrue(ClientAddress.isIpLiteral("10.0.0.1"));
        assertTrue(ClientAddress.isIpLiteral("::1"));
        for (String bad : new String[] {"", "localhost", "10.0.0.256", "fe80::1%eth0", "abc", "1".repeat(46)}) {
            assertFalse(ClientAddress.isIpLiteral(bad), bad);
        }
    }
}
