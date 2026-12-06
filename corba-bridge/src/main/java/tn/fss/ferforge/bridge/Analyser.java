package tn.fss.ferforge.bridge;

import FerForge.AnalysisReport;
import FerForge.AnalysisRequest;
import FerForge.InvalidRequest;

/** The fairness service as the bridge sees it: the Python one through CORBA, or a stand-in in tests. */
public interface Analyser {

    AnalysisReport analyse(AnalysisRequest request) throws InvalidRequest;

    String version();
}
