package tn.fss.ferforge.bridge;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import FerForge.AnalysisRequest;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

/**
 * Threat model T53, T54 and ASVS v5.0.0-2.2.1, 15.3.5: the bridge reads JSON as a plain tree and
 * maps it field by field onto the IDL structures; anything unexpected is refused with the rule it
 * broke.
 */
class RequestMapperTest {

    private static String refused(String json) {
        return assertThrows(RequestMapper.Invalid.class, () -> RequestMapper.request(RequestMapper.parse(json))).getMessage();
    }

    private static String refused(JsonNode node) {
        return refused(node.toString());
    }

    @Test
    void aSoundRequestBecomesTheIdlStructure() throws Exception {
        AnalysisRequest r = RequestMapper.request(RequestMapper.parse(Requests.request().toString()));
        assertEquals("R1", r.roundId);
        assertEquals(1, r.criteria.length);
        assertEquals(100.0, r.criteria[0].maxTenths);
        assertEquals(Arrays.asList("t0", "t1", "t2"), Arrays.asList(r.teams[0].id, r.teams[1].id, r.teams[2].id));
        assertEquals(4, r.evaluations.length);
        assertEquals("A", r.evaluations[1].judgeId);
        assertEquals(30.0, r.evaluations[1].totalTenths);
        assertEquals(60000L, r.evaluations[1].gapMillis);
        assertEquals("c1", r.evaluations[1].marks[0].criterionId);
        assertEquals("t2", r.assigned[0].teamId);
        assertEquals(0, r.bootstrapRuns);
        assertEquals(7L, r.seed);
    }

    @Test
    void textIsNeverReadAsAnObjectOfSomeClass() {
        // Jackson's polymorphic typing is never enabled: a class name is just text in a wrong place
        assertEquals("roundId must be 1 to 64 letters, digits, - or _",
                refused(Requests.request().put("roundId", "java.lang.Runtime")));
        ObjectNode typed = Requests.request();
        typed.putArray("roundId").add("java.util.HashMap").addObject();
        assertEquals("roundId must be 1 to 64 letters, digits, - or _", refused(typed));
    }

    @Test
    void unexpectedAndMissingFieldsAreRefused() {
        assertEquals("unexpected field note", refused(Requests.request().put("note", "x")));
        ObjectNode missing = Requests.request();
        missing.remove("seed");
        assertEquals("missing field seed", refused(missing));
        ObjectNode deep = Requests.request();
        ((ObjectNode) deep.get("evaluations").get(0)).put("extra", 1);
        assertEquals("unexpected field extra", refused(deep));
        for (String list : new String[] {"criteria", "teams", "assigned"}) {
            ObjectNode nested = Requests.request();
            ((ObjectNode) nested.get(list).get(0)).put("extra", 1);
            assertEquals("unexpected field extra", refused(nested), list);
        }
        ObjectNode mark = Requests.request();
        ((ObjectNode) mark.get("evaluations").get(0).get("marks").get(0)).put("extra", 1);
        assertEquals("unexpected field extra", refused(mark));
        assertEquals("unexpected field (odd name)", refused(Requests.request().put("<b> \n", 1)), "a name is never echoed as it came");
        assertEquals("the request must be an object", refused("[1,2]"));
    }

    @Test
    void numbersMustHaveTheirExactType() {
        assertEquals("bootstrapRuns must be a whole number from 0 to 1000", refused(Requests.request().put("bootstrapRuns", "100")));
        assertEquals("bootstrapRuns must be a whole number from 0 to 1000", refused(Requests.request().put("bootstrapRuns", 10.5)));
        assertEquals("bootstrapRuns must be a whole number from 0 to 1000", refused(Requests.request().put("bootstrapRuns", true)));
        assertEquals("bootstrapRuns must be a whole number from 0 to 1000", refused(Requests.request().put("bootstrapRuns", 1001)));
        assertEquals("seed must be a whole number from 0 to 9223372036854775807", refused(Requests.request().put("seed", -1)));
        assertEquals("seed must be a whole number from 0 to 9223372036854775807",
                refused(Requests.request().toString().replace("\"seed\":7", "\"seed\":9223372036854775808")));
        ObjectNode text = Requests.request();
        ((ObjectNode) text.get("evaluations").get(0)).put("totalTenths", "50");
        assertEquals("totalTenths must be a number from 0 to 1000000", refused(text));
        ObjectNode negative = Requests.request();
        ((ObjectNode) negative.get("teams").get(0)).put("extraTenths", -0.5);
        assertEquals("extraTenths must be a number from 0 to 1000000", refused(negative));
        ObjectNode gap = Requests.request();
        ((ObjectNode) gap.get("evaluations").get(0)).put("gapMillis", -2);
        assertEquals("gapMillis must be a whole number from -1 to 604800000", refused(gap));
    }

    @Test
    void notANumberAndInfinityAreNotJson() {
        assertEquals("not JSON", refused(Requests.request().toString().replace("\"maxTenths\":100", "\"maxTenths\":NaN")));
        assertEquals("not JSON", refused(Requests.request().toString().replace("\"maxTenths\":100", "\"maxTenths\":Infinity")));
        assertEquals("not JSON", refused("{\"roundId\":\"R1\"} trailing"));
        assertEquals("not JSON", refused("{\"roundId\":\"R1\",\"roundId\":\"R2\"}"), "a key given twice");
    }

    @Test
    void deepNestingAndHugeTextAreRefusedWhileReading() {
        StringBuilder deep = new StringBuilder();
        for (int i = 0; i < 100; i++) {
            deep.append('[');
        }
        assertEquals("not JSON", refused(deep.toString()));
        StringBuilder big = new StringBuilder("{\"roundId\":\"");
        for (int i = 0; i < 2_000; i++) {
            big.append('a');
        }
        assertEquals("not JSON", refused(big.append("\"}").toString()));
        StringBuilder longNumber = new StringBuilder("{\"seed\":");
        for (int i = 0; i < 100; i++) {
            longNumber.append('9');
        }
        assertEquals("not JSON", refused(longNumber.append('}').toString()));
    }

    @Test
    void listsAreCappedAtTheSameLimitsAsThePythonService() {
        ObjectNode many = Requests.request();
        ArrayNode teams = many.putArray("teams");
        for (int i = 0; i < 201; i++) {
            ObjectNode t = teams.addObject();
            t.put("id", "t" + i);
            t.put("extraTenths", 0);
        }
        assertEquals("teams must list 1 to 200 items", refused(many));
        many.putArray("teams");
        assertEquals("teams must list 1 to 200 items", refused(many));
        ObjectNode marks = Requests.request();
        ArrayNode list = ((ObjectNode) marks.get("evaluations").get(0)).putArray("marks");
        for (int i = 0; i < 65; i++) {
            list.addObject().put("criterionId", "c1").put("tenths", 1);
        }
        assertEquals("marks must list 0 to 64 items", refused(marks));
        assertEquals("criteria must list 1 to 64 items", refused(Requests.request().set("criteria", Requests.JSON.createArrayNode())));
    }

    @Test
    void theCapsHoldAtTheirExactValue() throws Exception {
        ObjectNode r = Requests.request();
        ArrayNode teams = r.putArray("teams");
        for (int i = 0; i < 200; i++) {
            teams.addObject().put("id", "t" + i).put("extraTenths", 1_000_000);
        }
        ArrayNode marks = ((ObjectNode) r.get("evaluations").get(0)).putArray("marks");
        for (int i = 0; i < 64; i++) {
            marks.addObject().put("criterionId", "c1").put("tenths", 0);
        }
        r.put("bootstrapRuns", 1000);
        ((ObjectNode) r.get("evaluations").get(0)).put("gapMillis", 604_800_000L);
        AnalysisRequest mapped = RequestMapper.request(RequestMapper.parse(r.toString()));
        assertEquals(200, mapped.teams.length);
        assertEquals(64, mapped.evaluations[0].marks.length);
        assertEquals(1000, mapped.bootstrapRuns);
        assertEquals(604_800_000L, mapped.evaluations[0].gapMillis);
    }

    @Test
    void idsFollowTheProjectsPattern() {
        ObjectNode bad = Requests.request();
        ((ObjectNode) bad.get("evaluations").get(0)).put("judgeId", "A B");
        assertEquals("judgeId must be 1 to 64 letters, digits, - or _", refused(bad));
        ObjectNode empty = Requests.request();
        ((ObjectNode) empty.get("assigned").get(0)).put("teamId", "");
        assertEquals("teamId must be 1 to 64 letters, digits, - or _", refused(empty));
    }

    @Test
    void aReportBecomesJsonWithTheIdlFieldNames() {
        ObjectNode json = RequestMapper.report(Requests.report());
        assertEquals("R1", json.get("roundId").asText());
        assertEquals(7L, json.get("seed").asLong());
        assertTrue(json.get("connected").asBoolean());
        JsonNode team = json.get("teams").get(0);
        assertEquals("t0", team.get("teamId").asText());
        assertEquals(70.0, team.get("adjusted").asDouble());
        assertEquals(1, team.get("adjustedRank").asInt());
        assertTrue(team.get("rawKnown").asBoolean());
        JsonNode judge = json.get("judges").get(0);
        assertEquals(-25.5, judge.get("leniencyLow").asDouble());
        assertEquals("", judge.get("winnerWithout").asText());
        assertEquals(60000L, judge.get("medianGapMillis").asLong());
        assertFalse(json.get("criteria").get(0).get("alphaKnown").asBoolean());
        assertEquals("t2", json.get("missing").get(0).get("teamId").asText());
        assertEquals("[[\"t0\",\"t1\"]]", json.get("ties").toString());
        assertEquals("rankings-differ", json.get("flags").get(0).get("code").asText());
        assertEquals(16, json.size(), "every field of the report, nothing else");
        assertArrayEquals(new String[] {"teamId", "evaluations", "rawKnown", "rawMean", "rawRank", "adjustedKnown", "adjusted",
                "adjustedRank", "rankLow", "rankHigh", "keepsRankShare"}, fieldNames(team));
    }

    private static String[] fieldNames(JsonNode node) {
        java.util.List<String> names = new java.util.ArrayList<>();
        node.fieldNames().forEachRemaining(names::add);
        return names.toArray(new String[0]);
    }
}
