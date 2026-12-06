"""The CORBA face of the fairness analysis (design F12, F13; ADR 0002).

The Java 8 bridge reaches this servant over IIOP at corbaloc::<host>:2809/FerForgeFairness. The
contract is idl/FerForge.idl. The servant turns the IDL request into a plain dict, calls
ferforge_fairness.analysis.analyse, and turns the dict it returns back into IDL structs.

What it guards (threat model T53, T54; failure rows of section 4m):
- the ORB reads only fixed structures (the IDL has no `any` and no value types);
- the largest message is 8 MiB (giopMaxMsgSize);
- one analysis at a time; a second caller gets "busy" at once instead of waiting;
- an unexpected error is logged by class name only and the caller gets "analysis failed",
  so no request data and no error text leave through the log or the wire.
"""

import logging
import os
import sys
import threading

import numpy
from omniORB import CORBA, findType, tcInternal
import FerForge
import FerForge__POA

from ferforge_fairness import analysis, limits

log = logging.getLogger("ferforge_fairness")

OBJECT_ID = b"FerForgeFairness"
DEFAULT_PORT = 2809
MAX_MESSAGE_BYTES = 8 * 1024 * 1024

# ------------------------------------------------------------------ IDL structs <-> plain dicts
#
# omniORBpy describes every IDL type with a descriptor tuple (see omniORB/tcInternal.py):
#   struct:   (tv_struct, class, repoId, name, field1, desc1, field2, desc2, ...)
#   sequence: (tv_sequence, element descriptor, bound)
#   alias:    (tv_alias, repoId, name, descriptor)
#   simple types are plain integers (tv_long, tv_double, ...); a string is (tv_string, bound).
# The conversion follows the descriptor, so it works for every struct of the contract.

_INT_RANGES = {
    tcInternal.tv_long: (-2 ** 31, 2 ** 31 - 1),
    tcInternal.tv_longlong: (-2 ** 63, 2 ** 63 - 1),
}


def _resolve(desc):
    while True:
        if isinstance(desc, str):          # a repository id given instead of the descriptor
            found = findType(desc)
            if found is None:
                raise TypeError("unknown IDL type")
            desc = found
        elif isinstance(desc, tuple) and desc[0] == tcInternal.tv_alias:
            desc = desc[3]
        else:
            return desc


def _kind(desc):
    return desc[0] if isinstance(desc, tuple) else desc


def _from_wire(desc, value):
    desc = _resolve(desc)
    kind = _kind(desc)
    if kind == tcInternal.tv_struct:
        return {desc[i]: _from_wire(desc[i + 1], getattr(value, desc[i]))
                for i in range(4, len(desc), 2)}
    if kind == tcInternal.tv_sequence:
        return [_from_wire(desc[1], item) for item in value]
    return value


def _to_wire(desc, value):
    desc = _resolve(desc)
    kind = _kind(desc)
    if kind == tcInternal.tv_struct:
        if not isinstance(value, dict):
            raise TypeError("expected an object")
        names = [desc[i] for i in range(4, len(desc), 2)]
        if set(value) != set(names):
            raise ValueError("fields do not match the contract")
        args = [_to_wire(desc[i + 1], value[desc[i]]) for i in range(4, len(desc), 2)]
        return desc[1](*args)
    if kind == tcInternal.tv_sequence:
        if not isinstance(value, (list, tuple)):
            raise TypeError("expected a list")
        return [_to_wire(desc[1], item) for item in value]
    if kind in _INT_RANGES:
        if isinstance(value, bool) or not isinstance(value, int):
            raise TypeError("expected a whole number")
        low, high = _INT_RANGES[kind]
        if not low <= value <= high:
            raise ValueError("whole number out of range")
        return value
    if kind == tcInternal.tv_double:
        if isinstance(value, bool) or not isinstance(value, (int, float)):
            raise TypeError("expected a number")
        return float(value)
    if kind == tcInternal.tv_boolean:
        if not isinstance(value, bool):
            raise TypeError("expected true or false")
        return value
    if kind == tcInternal.tv_string:
        if not isinstance(value, str):
            raise TypeError("expected text")
        return value
    raise TypeError("type not allowed by the contract")


def to_plain(struct):
    """An IDL struct (any depth) as a dict whose keys are the IDL field names."""
    return _from_wire(findType(struct._NP_RepositoryId), struct)


def to_struct(struct_class, plain):
    """A dict with exactly the IDL field names as the IDL struct `struct_class`. Strict: a
    missing or extra field, a wrong type or a number out of range raises."""
    return _to_wire(findType(struct_class._NP_RepositoryId), plain)


# ------------------------------------------------------------------ the servant


class FairnessServant(FerForge__POA.FairnessService):
    def __init__(self):
        self._busy = threading.Lock()

    def analyse(self, request):
        if not self._busy.acquire(blocking=False):
            raise FerForge.InvalidRequest("busy")
        try:
            report = analysis.analyse(to_plain(request))
            return to_struct(FerForge.AnalysisReport, report)
        except limits.InvalidRequest as refused:
            raise FerForge.InvalidRequest(str(refused))
        except FerForge.InvalidRequest:
            raise
        except Exception as error:
            # The class name only: the text of an error may quote request data.
            log.error("analysis failed: %s", type(error).__name__)
            raise FerForge.InvalidRequest("analysis failed")
        finally:
            self._busy.release()

    def version(self):
        return "ferforge-fairness 1; numpy " + numpy.__version__


# ------------------------------------------------------------------ start up


def main():
    logging.basicConfig(stream=sys.stderr, level=logging.INFO,
                        format="%(asctime)s %(levelname)s %(message)s")
    port = int(os.environ.get("FERFORGE_FAIRNESS_PORT", str(DEFAULT_PORT)))
    orb = CORBA.ORB_init(
        [sys.argv[0],
         "-ORBendPoint", "giop:tcp::%d" % port,
         "-ORBgiopMaxMsgSize", str(MAX_MESSAGE_BYTES)],
        CORBA.ORB_ID)
    ins_poa = orb.resolve_initial_references("omniINSPOA")
    ins_poa.activate_object_with_id(OBJECT_ID, FairnessServant())
    ins_poa._get_the_POAManager().activate()
    print("Fer forge fairness service ready on port %d" % port, flush=True)
    orb.run()


if __name__ == "__main__":
    main()
