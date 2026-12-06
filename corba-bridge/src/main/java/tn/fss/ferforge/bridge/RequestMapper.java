package tn.fss.ferforge.bridge;

import FerForge.AnalysisReport;
import FerForge.AnalysisRequest;
import FerForge.CriterionInfo;
import FerForge.CriterionResult;
import FerForge.Evaluation;
import FerForge.Flag;
import FerForge.JudgeResult;
import FerForge.Mark;
import FerForge.Pair;
import FerForge.TeamInfo;
import FerForge.TeamResult;
import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Maps the score server's JSON onto the structures of {@code idl/FerForge.idl}, and a report back
 * to JSON with the same field names (threat model T53, T54). JSON is read as a plain tree: no class
 * name in it is ever looked at. Each object must hold exactly its fields, each of the exact type
 * and within the limits the Python service also applies (ASVS v5.0.0-2.2.1, 15.3.5). What links
 * the fields together, such as an evaluation naming a known team, is checked by that service.
 */
public final class RequestMapper {

    /** A request that breaks a rule; the message names the rule. */
    public static final class Invalid extends Exception {
        private static final long serialVersionUID = 1L;

        Invalid(String rule) {
            super(rule);
        }
    }

    static final int MAX_TENTHS = 1_000_000;
    static final long MAX_GAP_MILLIS = 604_800_000L;

    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");

    static final ObjectMapper JSON = new ObjectMapper(JsonFactory.builder()
            .streamReadConstraints(StreamReadConstraints.builder()
                    .maxNestingDepth(10).maxStringLength(1_000).maxNameLength(100).maxNumberLength(40).build())
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .build())
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    private RequestMapper() {}

    public static JsonNode parse(String line) throws Invalid {
        try {
            return JSON.readTree(line);
        } catch (JsonProcessingException e) {
            throw new Invalid("not JSON"); // the parser's own message may quote the data
        }
    }

    public static AnalysisRequest request(JsonNode node) throws Invalid {
        fields(node, "roundId", "criteria", "teams", "evaluations", "assigned", "bootstrapRuns", "seed");
        AnalysisRequest r = new AnalysisRequest();
        r.roundId = id(node, "roundId");
        r.bootstrapRuns = (int) whole(node, "bootstrapRuns", 0, 1_000);
        r.seed = whole(node, "seed", 0, Long.MAX_VALUE);
        JsonNode criteria = list(node, "criteria", 1, 64);
        JsonNode teams = list(node, "teams", 1, 200);
        JsonNode evaluations = list(node, "evaluations", 0, 20_000);
        JsonNode assigned = list(node, "assigned", 0, 60_000);

        r.criteria = new CriterionInfo[criteria.size()];
        for (int i = 0; i < r.criteria.length; i++) {
            JsonNode c = criteria.get(i);
            fields(c, "id", "maxTenths");
            r.criteria[i] = new CriterionInfo(id(c, "id"), tenths(c, "maxTenths"));
        }
        r.teams = new TeamInfo[teams.size()];
        for (int i = 0; i < r.teams.length; i++) {
            JsonNode t = teams.get(i);
            fields(t, "id", "extraTenths");
            r.teams[i] = new TeamInfo(id(t, "id"), tenths(t, "extraTenths"));
        }
        r.evaluations = new Evaluation[evaluations.size()];
        for (int i = 0; i < r.evaluations.length; i++) {
            r.evaluations[i] = evaluation(evaluations.get(i));
        }
        r.assigned = new Pair[assigned.size()];
        for (int i = 0; i < r.assigned.length; i++) {
            JsonNode p = assigned.get(i);
            fields(p, "judgeId", "teamId");
            r.assigned[i] = new Pair(id(p, "judgeId"), id(p, "teamId"));
        }
        return r;
    }

    private static Evaluation evaluation(JsonNode e) throws Invalid {
        fields(e, "judgeId", "teamId", "totalTenths", "marks", "gapMillis");
        JsonNode list = list(e, "marks", 0, 64);
        Mark[] marks = new Mark[list.size()];
        for (int i = 0; i < marks.length; i++) {
            JsonNode m = list.get(i);
            fields(m, "criterionId", "tenths");
            marks[i] = new Mark(id(m, "criterionId"), tenths(m, "tenths"));
        }
        return new Evaluation(id(e, "judgeId"), id(e, "teamId"), tenths(e, "totalTenths"), marks,
                whole(e, "gapMillis", -1, MAX_GAP_MILLIS));
    }

    /** The object holds exactly these fields. */
    static void fields(JsonNode node, String... names) throws Invalid {
        if (!node.isObject()) {
            throw new Invalid("the request must be an object");
        }
        List<String> expected = Arrays.asList(names);
        Iterator<String> given = node.fieldNames();
        while (given.hasNext()) {
            String name = given.next();
            if (!expected.contains(name)) {
                throw new Invalid("unexpected field " + (ID.matcher(name).matches() ? name : "(odd name)"));
            }
        }
        for (String name : names) {
            if (!node.has(name)) {
                throw new Invalid("missing field " + name);
            }
        }
    }

    private static String id(JsonNode node, String field) throws Invalid {
        JsonNode value = node.get(field);
        if (!value.isTextual() || !ID.matcher(value.textValue()).matches()) {
            throw new Invalid(field + " must be 1 to 64 letters, digits, - or _");
        }
        return value.textValue();
    }

    private static long whole(JsonNode node, String field, long min, long max) throws Invalid {
        JsonNode value = node.get(field);
        if (!value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() < min || value.longValue() > max) {
            throw new Invalid(field + " must be a whole number from " + min + " to " + max);
        }
        return value.longValue();
    }

    private static double tenths(JsonNode node, String field) throws Invalid {
        JsonNode value = node.get(field);
        if (!value.isNumber() || !(value.doubleValue() >= 0 && value.doubleValue() <= MAX_TENTHS)) {
            throw new Invalid(field + " must be a number from 0 to " + MAX_TENTHS);
        }
        return value.doubleValue();
    }

    private static JsonNode list(JsonNode node, String field, int min, int max) throws Invalid {
        JsonNode value = node.get(field);
        if (!value.isArray() || value.size() < min || value.size() > max) {
            throw new Invalid(field + " must list " + min + " to " + max + " items");
        }
        return value;
    }

    public static ObjectNode report(AnalysisReport r) {
        ObjectNode out = JSON.createObjectNode();
        out.put("roundId", r.roundId).put("software", r.software).put("seed", r.seed)
                .put("bootstrapRuns", r.bootstrapRuns).put("resamplesUsed", r.resamplesUsed)
                .put("connected", r.connected).put("groups", r.groups).put("rangesFor", r.rangesFor);
        ArrayNode teams = out.putArray("teams");
        for (TeamResult t : r.teams) {
            teams.addObject().put("teamId", t.teamId).put("evaluations", t.evaluations)
                    .put("rawKnown", t.rawKnown).put("rawMean", t.rawMean).put("rawRank", t.rawRank)
                    .put("adjustedKnown", t.adjustedKnown).put("adjusted", t.adjusted).put("adjustedRank", t.adjustedRank)
                    .put("rankLow", t.rankLow).put("rankHigh", t.rankHigh).put("keepsRankShare", t.keepsRankShare);
        }
        ArrayNode judges = out.putArray("judges");
        for (JudgeResult j : r.judges) {
            judges.addObject().put("judgeId", j.judgeId).put("evaluations", j.evaluations)
                    .put("leniencyKnown", j.leniencyKnown).put("leniency", j.leniency)
                    .put("leniencyLow", j.leniencyLow).put("leniencyHigh", j.leniencyHigh)
                    .put("residualRms", j.residualRms).put("winnerWithout", j.winnerWithout)
                    .put("maxRankShiftWithout", j.maxRankShiftWithout)
                    .put("timedEvaluations", j.timedEvaluations).put("medianGapMillis", j.medianGapMillis);
        }
        ArrayNode criteria = out.putArray("criteria");
        for (CriterionResult c : r.criteria) {
            criteria.addObject().put("criterionId", c.criterionId).put("marks", c.marks).put("mean", c.mean)
                    .put("sd", c.sd).put("minimum", c.minimum).put("maximum", c.maximum)
                    .put("alphaKnown", c.alphaKnown).put("alpha", c.alpha);
        }
        out.put("missingCount", r.missingCount);
        ArrayNode missing = out.putArray("missing");
        for (Pair p : r.missing) {
            missing.addObject().put("judgeId", p.judgeId).put("teamId", p.teamId);
        }
        ArrayNode ties = out.putArray("ties");
        for (String[] group : r.ties) {
            ArrayNode list = ties.addArray();
            for (String team : group) {
                list.add(team);
            }
        }
        out.put("medianGapMillis", r.medianGapMillis);
        ArrayNode flags = out.putArray("flags");
        for (Flag f : r.flags) {
            flags.addObject().put("code", f.code).put("subject", f.subject).put("message", f.message);
        }
        return out;
    }
}
