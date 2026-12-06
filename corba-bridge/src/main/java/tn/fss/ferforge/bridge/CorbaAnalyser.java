package tn.fss.ferforge.bridge;

import FerForge.AnalysisReport;
import FerForge.AnalysisRequest;
import FerForge.FairnessService;
import FerForge.FairnessServiceHelper;
import FerForge.InvalidRequest;
import org.omg.CORBA.ORB;

/**
 * Calls the Python fairness service with the JDK's own ORB (ADR 0002). The service is named by a
 * {@code corbaloc} address: host, port and object key, so no naming service has to run. The
 * reference is resolved for each call: after the Python service restarts, the next call finds it.
 */
public final class CorbaAnalyser implements Analyser {

    private final ORB orb;
    private final String corbaloc;

    public CorbaAnalyser(ORB orb, String corbaloc) {
        this.orb = orb;
        this.corbaloc = corbaloc;
    }

    private FairnessService service() {
        return FairnessServiceHelper.narrow(orb.string_to_object(corbaloc));
    }

    @Override
    public AnalysisReport analyse(AnalysisRequest request) throws InvalidRequest {
        return service().analyse(request);
    }

    @Override
    public String version() {
        return service().version();
    }
}
