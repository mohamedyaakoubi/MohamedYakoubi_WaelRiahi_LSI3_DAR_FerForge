package tn.fss.ferforge.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.omg.CORBA.ORB;

/**
 * Java 8 to Python through CORBA for real (design F12, N10): the JDK's ORB calls the omniORBpy
 * servant over IIOP. It runs when FERFORGE_FAIRNESS_CORBALOC names a running fairness service
 * (the S7 script starts one in Docker); otherwise it is skipped.
 */
class CorbaIntegrationTest {

    private static Bridge bridge() {
        String corbaloc = System.getenv("FERFORGE_FAIRNESS_CORBALOC");
        assumeTrue(corbaloc != null && !corbaloc.isEmpty(), "no fairness service named");
        ORB orb = ORB.init(new String[0], new Properties());
        return new Bridge(new CorbaAnalyser(orb, corbaloc), 60_000);
    }

    @Test
    void theWorkedCaseComesBackFromPython() throws Exception {
        Bridge bridge = bridge();
        JsonNode ping = Requests.JSON.readTree(bridge.handle("{\"op\":\"ping\"}"));
        assertTrue(ping.get("ok").asBoolean(), ping.toString());
        assertTrue(ping.get("version").asText().startsWith("ferforge-fairness 1; numpy "));

        JsonNode out = Requests.JSON.readTree(bridge.handle(Requests.analyse(Requests.request()).toString()));
        assertTrue(out.get("ok").asBoolean(), out.toString());
        JsonNode report = out.get("report");
        assertTrue(report.get("connected").asBoolean());
        // the hand-worked case: adjusted 70, 50, 40; the harsh judge A at -20
        assertEquals(70.0, report.get("teams").get(0).get("adjusted").asDouble());
        assertEquals(50.0, report.get("teams").get(1).get("adjusted").asDouble());
        assertEquals(40.0, report.get("teams").get(2).get("adjusted").asDouble());
        assertEquals(-20.0, report.get("judges").get(0).get("leniency").asDouble());
        assertEquals(1, report.get("missingCount").asInt());
    }

    @Test
    void aRefusalCrossesAsTheIdlException() throws Exception {
        Bridge bridge = bridge();
        ObjectNode request = Requests.request();
        ((ObjectNode) request.get("evaluations").get(0)).put("teamId", "t9");
        JsonNode out = Requests.JSON.readTree(bridge.handle(Requests.analyse(request).toString()));
        assertFalse(out.get("ok").asBoolean());
        assertEquals("refused by the fairness service: evaluation of unknown team t9", out.get("error").asText());
    }
}
