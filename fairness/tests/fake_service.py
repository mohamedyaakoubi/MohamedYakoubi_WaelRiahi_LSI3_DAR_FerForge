"""Starts the real CORBA servant with a stand-in for the analysis, for test_corba.py.

Run as a separate process (so the calls cross a real IIOP connection, not a shortcut inside one
ORB). The stand-in `analyse` answers according to the request's `roundId`:

    "invalid"  raises limits.InvalidRequest("too many teams")
    "boom"     raises RuntimeError with a text that must never reach the client
    "slow"     takes 2 seconds, so a second call can meet the lock
    anything else: returns a full report that carries the request back as JSON in one flag

Usage: python fake_service.py <port>
"""

import json
import os
import sys
import time
import types

# The stand-ins replace the modules only for this process; the servant must use whatever
# `ferforge_fairness.analysis` and `ferforge_fairness.limits` are at call time.
import ferforge_fairness

limits = types.ModuleType("ferforge_fairness.limits")


class InvalidRequest(Exception):
    pass


limits.InvalidRequest = InvalidRequest

analysis = types.ModuleType("ferforge_fairness.analysis")


def analyse(request):
    round_id = request["roundId"]
    if round_id == "invalid":
        raise InvalidRequest("too many teams")
    if round_id == "boom":
        raise RuntimeError("secret detail 12345")
    if round_id == "slow":
        time.sleep(2.0)
    return {
        "roundId": round_id,
        "software": "fake 1",
        "seed": request["seed"],
        "bootstrapRuns": request["bootstrapRuns"],
        "resamplesUsed": 7,
        "connected": True,
        "groups": 1,
        "rangesFor": "adjusted",
        "teams": [{
            "teamId": "t1", "evaluations": 3, "rawKnown": True, "rawMean": 71.5, "rawRank": 1,
            "adjustedKnown": False, "adjusted": 0.0, "adjustedRank": 0, "rankLow": 1,
            "rankHigh": 2, "keepsRankShare": 0.875,
        }],
        "judges": [{
            "judgeId": "j1", "evaluations": 3, "leniencyKnown": True, "leniency": -1.25,
            "leniencyLow": -2.5, "leniencyHigh": 0.125, "residualRms": 0.5,
            "winnerWithout": "t1", "maxRankShiftWithout": 2, "timedEvaluations": 2,
            "medianGapMillis": 2 ** 40,
        }],
        "criteria": [{
            "criterionId": "c1", "marks": 9, "mean": 6.5, "sd": 1.5, "minimum": 2.0,
            "maximum": 10.0, "alphaKnown": True, "alpha": 0.75,
        }],
        "missingCount": len(request["assigned"]),
        "missing": request["assigned"],
        "ties": [["t1", "t2"], ["t3"], []],
        "medianGapMillis": -1,
        "flags": [{"code": "echo", "subject": "request",
                   "message": json.dumps(request, sort_keys=True)}],
    }


analysis.analyse = analyse

sys.modules["ferforge_fairness.limits"] = limits
sys.modules["ferforge_fairness.analysis"] = analysis
ferforge_fairness.limits = limits
ferforge_fairness.analysis = analysis

from ferforge_fairness import corba_server  # noqa: E402

if __name__ == "__main__":
    os.environ["FERFORGE_FAIRNESS_PORT"] = sys.argv[1]
    corba_server.main()
