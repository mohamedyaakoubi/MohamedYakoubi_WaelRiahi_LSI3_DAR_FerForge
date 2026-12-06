package tn.fss.ferforge.bridge;

import FerForge.AnalysisReport;
import FerForge.CriterionResult;
import FerForge.Flag;
import FerForge.JudgeResult;
import FerForge.Pair;
import FerForge.TeamResult;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** Sound requests and reports for the tests, built field by field. */
final class Requests {

    static final ObjectMapper JSON = new ObjectMapper();

    private Requests() {}

    static ObjectNode evaluation(String judge, String team, double total, long gap) {
        ObjectNode e = JSON.createObjectNode();
        e.put("judgeId", judge);
        e.put("teamId", team);
        e.put("totalTenths", total);
        ArrayNode marks = e.putArray("marks");
        ObjectNode mark = marks.addObject();
        mark.put("criterionId", "c1");
        mark.put("tenths", total);
        e.put("gapMillis", gap);
        return e;
    }

    /** The worked case of the analysis tests: judge A sees t0 and t1, judge B sees t1 and t2. */
    static ObjectNode request() {
        ObjectNode r = JSON.createObjectNode();
        r.put("roundId", "R1");
        ObjectNode criterion = r.putArray("criteria").addObject();
        criterion.put("id", "c1");
        criterion.put("maxTenths", 100);
        ArrayNode teams = r.putArray("teams");
        for (String t : new String[] {"t0", "t1", "t2"}) {
            ObjectNode team = teams.addObject();
            team.put("id", t);
            team.put("extraTenths", 0.0);
        }
        ArrayNode evaluations = r.putArray("evaluations");
        evaluations.add(evaluation("A", "t0", 50, -1));
        evaluations.add(evaluation("A", "t1", 30, 60000));
        evaluations.add(evaluation("B", "t1", 70, -1));
        evaluations.add(evaluation("B", "t2", 60, 30000));
        ObjectNode pair = r.putArray("assigned").addObject();
        pair.put("judgeId", "A");
        pair.put("teamId", "t2");
        r.put("bootstrapRuns", 0);
        r.put("seed", 7);
        return r;
    }

    static ObjectNode analyse(ObjectNode request) {
        ObjectNode line = JSON.createObjectNode();
        line.put("op", "analyse");
        line.set("request", request);
        return line;
    }

    static AnalysisReport report() {
        return new AnalysisReport("R1", "fake 1", 7L, 0, 0, true, 1, "adjusted",
                new TeamResult[] {new TeamResult("t0", 1, true, 50.0, 2, true, 70.0, 1, 1, 1, 1.0)},
                new JudgeResult[] {new JudgeResult("A", 2, true, -20.0, -25.5, -14.0, 0.0, "", 0, 1, 60000L)},
                new CriterionResult[] {new CriterionResult("c1", 4, 52.5, 16.58, 30.0, 70.0, false, 0.0)},
                1, new Pair[] {new Pair("A", "t2")}, new String[][] {{"t0", "t1"}}, 45000L,
                new Flag[] {new Flag("rankings-differ", "t0", "the adjusted ranking puts t0 first")});
    }
}
