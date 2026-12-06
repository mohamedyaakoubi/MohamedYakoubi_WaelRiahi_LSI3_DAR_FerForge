package tn.fss.ferforge.audit;

import java.util.ArrayList;
import java.util.List;
import tn.fss.ferforge.common.record.Anchor;
import tn.fss.ferforge.common.record.RecordChain;

/**
 * Compares the anchors on the Hedera testnet with a copy of the record (design F11; threat model
 * T49, T50). The ledger's order and consensus times are outside anyone's control, so a record
 * changed, or removed, after an anchor no longer matches it. Records after the last anchor are
 * reported as not anchored yet, never as wrong.
 */
public final class AnchorAudit {

    /** The topic's keys as the mirror node shows them. */
    public record Topic(boolean hasAdminKey, boolean hasSubmitKey, boolean deleted) {}

    /** One message of the topic: its sequence number, its consensus time and its bytes. */
    public record LedgerMessage(long sequence, String consensusTime, byte[] bytes) {}

    /** What the anchors say. */
    public record Result(int anchorsChecked, long lastAnchoredPosition, String lastAnchoredAt, int otherMessages,
                         List<String> problems) {
        public String describe(int records) {
            String others = otherMessages == 0 ? "" : "; " + otherMessages + " other message" + (otherMessages == 1 ? "" : "s")
                    + " on the topic";
            if (anchorsChecked == 0) {
                return "anchors: none for this event" + others;
            }
            if (lastAnchoredPosition < 0) {
                return "anchors: " + anchorsChecked + " checked, none matches the record" + others;
            }
            long later = records - 1 - lastAnchoredPosition;
            return "anchors: " + anchorsChecked + " checked; the record is anchored up to record " + lastAnchoredPosition
                    + " (consensus time " + lastAnchoredAt + "); " + (later <= 0 ? "no later record"
                    : later + " later record" + (later == 1 ? "" : "s") + " not anchored yet") + others;
        }
    }

    private AnchorAudit() {}

    public static Result check(List<RecordChain.Link> links, String event, Topic topic, List<LedgerMessage> messages) {
        List<String> problems = new ArrayList<>();
        if (topic.hasAdminKey()) {
            problems.add("the topic has an admin key: its owner could change or delete it");
        }
        if (!topic.hasSubmitKey()) {
            problems.add("the topic has no submit key: anyone could post anchors");
        }
        if (topic.deleted()) {
            problems.add("the topic was deleted");
        }
        int checked = 0;
        int others = 0;
        long last = -1;
        String lastAt = "";
        for (LedgerMessage message : messages) {
            Anchor anchor;
            try {
                anchor = Anchor.parse(message.bytes());
            } catch (IllegalArgumentException e) {
                others++;
                continue;
            }
            if (!anchor.event().equals(event)) {
                continue;
            }
            checked++;
            String where = "anchor " + message.sequence() + " (consensus time " + message.consensusTime() + ")";
            if (anchor.position() >= links.size()) {
                problems.add(where + " names record " + anchor.position() + ", but the record has only " + links.size()
                        + " records: records were removed");
            } else if (!links.get((int) anchor.position()).hash().equals(anchor.head())) {
                problems.add(where + " names record " + anchor.position() + " with another fingerprint: "
                        + "the record was changed after that time");
            } else if (anchor.position() >= last) {
                last = anchor.position();
                lastAt = message.consensusTime();
            }
        }
        return new Result(checked, last, lastAt, others, problems);
    }
}
