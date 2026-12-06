"""Measures one analysis at the request caps (threat model T54): 200 teams, 100 judges who each
evaluate every team (20,000 evaluations), 64 criteria marked in each, and the largest bootstrap.
Run it in the test image:
    docker run --rm ferforge-fairness-test python fairness/tests/worst_case.py [bootstrap runs]
It prints the time taken; the bridge stops waiting after 60 s."""

import sys
import time

import numpy as np

from ferforge_fairness import analysis, limits


def biggest_request(runs: int) -> dict:
    rng = np.random.default_rng(1)
    teams = ["t%d" % i for i in range(limits.MAX_TEAMS)]
    judges = ["j%d" % i for i in range(limits.MAX_EVALUATIONS // limits.MAX_TEAMS)]
    criteria = [{"id": "c%d" % i, "maxTenths": 100.0} for i in range(limits.MAX_CRITERIA)]
    evaluations = []
    for judge in judges:
        for team in teams:
            marks = [{"criterionId": c["id"], "tenths": float(rng.integers(0, 101))} for c in criteria]
            evaluations.append({"judgeId": judge, "teamId": team, "totalTenths": float(sum(m["tenths"] for m in marks)),
                                "marks": marks, "gapMillis": int(rng.integers(-1, 600_000))})
    return {"roundId": "R1", "criteria": criteria, "teams": [{"id": t, "extraTenths": 0.0} for t in teams],
            "evaluations": evaluations, "assigned": [{"judgeId": j, "teamId": t} for j in judges for t in teams],
            "bootstrapRuns": runs, "seed": 7}


if __name__ == "__main__":
    runs = int(sys.argv[1]) if len(sys.argv) > 1 else limits.MAX_BOOTSTRAP_RUNS
    request = biggest_request(runs)
    start = time.perf_counter()
    report = analysis.analyse(request)
    took = time.perf_counter() - start
    print("evaluations %d, teams %d, judges %d, criteria %d, bootstrap runs %d (used %d): %.1f s"
          % (len(request["evaluations"]), len(report["teams"]), len(report["judges"]), len(report["criteria"]),
             runs, report["resamplesUsed"], took))
