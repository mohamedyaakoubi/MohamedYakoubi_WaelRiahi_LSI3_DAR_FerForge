package tn.fss.ferforge.audit;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tn.fss.ferforge.common.record.Anchor;
import tn.fss.ferforge.common.record.RecordChain;

/** F11 and threat model T49, T50: the audit compares the ledger's anchors with the record. */
class AnchorAuditTest {

    private final List<RecordChain.Link> links = new ArrayList<>();
    private final List<AnchorAudit.LedgerMessage> ledger = new ArrayList<>();
    private static final AnchorAudit.Topic SOUND = new AnchorAudit.Topic(false, true, false);

    private void records(int count) {
        String prev = links.isEmpty() ? RecordChain.GENESIS : links.get(links.size() - 1).hash();
        for (int i = 0; i < count; i++) {
            RecordChain.Link link = RecordChain.link(links.size(), "score", Map.of("n", links.size()), 1_000L, prev);
            links.add(link);
            prev = link.hash();
        }
    }

    private void anchor(String event, long position, String head) {
        ledger.add(new AnchorAudit.LedgerMessage(ledger.size() + 1, "1765000000." + ledger.size(),
                new Anchor(event, position, head).toMessage()));
    }

    @Test
    void anchorsThatMatchTheRecordPassAndSayHowFarTheyReach() {
        records(5);
        anchor("e", 2, links.get(2).hash());
        anchor("other-event", 9, "b".repeat(64)); // another event on the same topic: not ours
        anchor("e", 3, links.get(3).hash());
        anchor("e", 3, links.get(3).hash()); // a retry sent twice: harmless
        AnchorAudit.Result r = AnchorAudit.check(links, "e", SOUND, ledger);
        assertEquals(List.of(), r.problems());
        assertEquals(3, r.anchorsChecked());
        assertEquals(3, r.lastAnchoredPosition());
        assertEquals("1765000000.3", r.lastAnchoredAt());
        assertEquals("anchors: 3 checked; the record is anchored up to record 3 (consensus time 1765000000.3); "
                + "1 later record not anchored yet", r.describe(links.size()));
    }

    @Test
    void aChangedRecordNoLongerMatchesItsAnchor() {
        records(4);
        anchor("e", 2, "c".repeat(64)); // the record at 2 was rewritten after this anchor
        assertEquals(List.of("anchor 1 (consensus time 1765000000.0) names record 2 with another fingerprint: "
                + "the record was changed after that time"), AnchorAudit.check(links, "e", SOUND, ledger).problems());
    }

    @Test
    void anAnchorBeyondTheRecordMeansRecordsWereRemoved() {
        records(3);
        anchor("e", 7, "d".repeat(64));
        assertEquals(List.of("anchor 1 (consensus time 1765000000.0) names record 7, but the record has only 3 records: "
                + "records were removed"), AnchorAudit.check(links, "e", SOUND, ledger).problems());
    }

    @Test
    void whenNoAnchorMatchesTheSummarySaysSoInsteadOfAPositionThatDoesNotExist() {
        records(4);
        anchor("e", 3, "c".repeat(64));
        assertEquals("anchors: 1 checked, none matches the record", AnchorAudit.check(links, "e", SOUND, ledger).describe(links.size()));
        ledger.clear();
        anchor("e", 0, links.get(0).hash());
        assertEquals("anchors: 1 checked; the record is anchored up to record 0 (consensus time 1765000000.0); "
                + "3 later records not anchored yet", AnchorAudit.check(links, "e", SOUND, ledger).describe(links.size()),
                "the first record is a real position");
    }

    @Test
    void anAnchorJustPastTheEndIsAlsoARemoval() {
        records(3);
        anchor("e", 3, "d".repeat(64)); // positions run 0 to 2
        assertEquals(1, AnchorAudit.check(links, "e", SOUND, ledger).problems().size());
        ledger.clear();
        anchor("e", 2, links.get(2).hash());
        assertEquals(List.of(), AnchorAudit.check(links, "e", SOUND, ledger).problems(), "the last record itself is fine");
    }

    @Test
    void aTopicThatCanBeChangedOrIsWrongIsAProblem() {
        records(1);
        assertEquals(List.of("the topic has an admin key: its owner could change or delete it"),
                AnchorAudit.check(links, "e", new AnchorAudit.Topic(true, true, false), ledger).problems());
        assertEquals(List.of("the topic has no submit key: anyone could post anchors"),
                AnchorAudit.check(links, "e", new AnchorAudit.Topic(false, false, false), ledger).problems());
        assertEquals(List.of("the topic was deleted"),
                AnchorAudit.check(links, "e", new AnchorAudit.Topic(false, true, true), ledger).problems());
    }

    @Test
    void messagesThatAreNotAnchorsAreCountedNotTrusted() {
        records(2);
        ledger.add(new AnchorAudit.LedgerMessage(1, "1765000000.0", "hello".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        AnchorAudit.Result r = AnchorAudit.check(links, "e", SOUND, ledger);
        assertEquals(List.of(), r.problems());
        assertEquals(1, r.otherMessages());
        assertEquals("anchors: none for this event; 1 other message on the topic", r.describe(links.size()));
    }
}
