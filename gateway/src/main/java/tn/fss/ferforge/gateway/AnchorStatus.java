package tn.fss.ferforge.gateway;

import java.util.List;
import java.util.Map;
import tn.fss.ferforge.audit.AnchorAudit;
import tn.fss.ferforge.audit.MirrorNode;

/**
 * What the ledger says about the record (design F11, F16), with the audit tool's own reader and
 * check. It is refreshed in the background, never by a visitor's request, so visitors cannot make
 * the gateway call the mirror node (threat model T65). When the mirror node does not answer, the
 * status says so: an old "ok" is never shown as a fresh one.
 */
final class AnchorStatus {

    private final MirrorNode mirror;
    private final GatewayConfig.AnchorSource source;
    private final RecordView record;
    private volatile Map<String, Object> status;

    AnchorStatus(MirrorNode mirror, GatewayConfig.AnchorSource source, RecordView record) {
        this.mirror = mirror;
        this.source = source;
        this.record = record;
        this.status = state("waiting");
    }

    static Map<String, Object> off() {
        return Map.of("state", "off");
    }

    Map<String, Object> current() {
        return status;
    }

    void refresh() {
        try {
            AnchorAudit.Topic topic = mirror.topic(source.topic());
            List<AnchorAudit.LedgerMessage> messages = mirror.messages(source.topic());
            // the record after the ledger: an anchor made meanwhile must not name a record not read yet
            AnchorAudit.Result r = AnchorAudit.check(record.fresh().links(), source.event(), topic, messages);
            status = Map.of("state", !r.problems().isEmpty() ? "problem" : r.anchorsChecked() == 0 ? "none" : "ok",
                    "topic", source.topic(), "checked", r.anchorsChecked(), "lastPosition", r.lastAnchoredPosition(),
                    "lastAt", r.lastAnchoredAt(), "problems", r.problems().size());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            status = state("unreachable");
        }
    }

    private Map<String, Object> state(String state) {
        return Map.of("state", state, "topic", source.topic());
    }
}
