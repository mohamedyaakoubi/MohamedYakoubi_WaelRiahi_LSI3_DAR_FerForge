package tn.fss.ferforge.bridge;

import FerForge.AnalysisRequest;
import FerForge.InvalidRequest;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.omg.CORBA.SystemException;

/**
 * Turns one request line into one answer line (design section 6, failure rows 4m). Requests:
 * {@code {"op":"ping"}} and {@code {"op":"analyse","request":{...}}}. Answers:
 * {@code {"ok":true,...}} or {@code {"ok":false,"error":"..."}} with a few plain words, never a
 * stack trace (ASVS v5.0.0-16.5.1).
 *
 * <p>One call of each kind runs at a time. The JDK's ORB has no call time limit, so a call runs on
 * its own thread and the bridge stops waiting after the limit; that kind of call stays "busy" until
 * the old one really ends, so slow calls never pile up (threat model T54).
 */
public final class Bridge {

    private static final int MAX_REASON = 200;

    private final Analyser analyser;
    private final long timeoutMillis;
    private final Semaphore analysing = new Semaphore(1);
    private final Semaphore pinging = new Semaphore(1);

    public Bridge(Analyser analyser, long timeoutMillis) {
        this.analyser = analyser;
        this.timeoutMillis = timeoutMillis;
    }

    /** Whether no analysis is running in the service. */
    boolean idle() {
        return analysing.availablePermits() == 1;
    }

    public String handle(String line) {
        try {
            JsonNode node = RequestMapper.parse(line);
            String op = node.path("op").asText("");
            if (op.equals("ping")) {
                RequestMapper.fields(node, "op");
                ObjectNode out = ok();
                return out.put("version", call(pinging, analyser::version)).toString();
            }
            if (op.equals("analyse")) {
                RequestMapper.fields(node, "op", "request");
                AnalysisRequest request = RequestMapper.request(node.get("request"));
                ObjectNode out = ok();
                out.set("report", RequestMapper.report(call(analysing, () -> analyser.analyse(request))));
                return out.toString();
            }
            return error("invalid request: unknown op");
        } catch (RequestMapper.Invalid e) {
            return error("invalid request: " + e.getMessage());
        } catch (TimeoutException e) {
            return error("timed out");
        } catch (Busy e) {
            return error("busy");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return error("stopping");
        } catch (ExecutionException e) {
            return error(reason(e.getCause()));
        }
    }

    private static final class Busy extends Exception {
        private static final long serialVersionUID = 1L;
    }

    private <T> T call(Semaphore turn, Callable<T> work) throws Busy, InterruptedException, ExecutionException, TimeoutException {
        if (!turn.tryAcquire()) {
            throw new Busy();
        }
        FutureTask<T> task = new FutureTask<>(() -> {
            try {
                return work.call();
            } finally {
                turn.release();
            }
        });
        Thread thread = new Thread(task, "fairness-call");
        thread.setDaemon(true);
        thread.start();
        return task.get(timeoutMillis, TimeUnit.MILLISECONDS);
    }

    private static String reason(Throwable cause) {
        if (cause instanceof InvalidRequest) {
            String reason = String.valueOf(((InvalidRequest) cause).reason);
            return "refused by the fairness service: " + reason.substring(0, Math.min(reason.length(), MAX_REASON));
        }
        // the class name only: an error's text may quote the request (ASVS v5.0.0-16.5.1)
        System.err.println("fairness call failed: " + cause.getClass().getName());
        return cause instanceof SystemException ? "fairness service unavailable" : "analysis failed";
    }

    private static ObjectNode ok() {
        return RequestMapper.JSON.createObjectNode().put("ok", true);
    }

    static String error(String text) {
        return RequestMapper.JSON.createObjectNode().put("ok", false).put("error", text).toString();
    }
}
