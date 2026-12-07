package tn.fss.ferforge.server.space;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Executor;
import tn.fss.ferforge.server.ai.AiHelpers;
import tn.fss.ferforge.server.ai.CommentChecks;
import tn.fss.ferforge.server.ai.DigestService;
import tn.fss.ferforge.server.ai.SummaryService;
import tn.fss.ferforge.server.anchor.AnchorWorker;
import tn.fss.ferforge.server.core.DigestBook;
import tn.fss.ferforge.server.core.Engine;
import tn.fss.ferforge.server.core.FeedbackStore;
import tn.fss.ferforge.server.core.Journal;
import tn.fss.ferforge.server.fairness.FairnessService;
import tn.fss.ferforge.server.offsite.OffsiteCopy;

/**
 * One space (tenant): its own record, comments and digests in a folder of its own, its own engine
 * (organizer key, events, codes, judges, rounds), and the services that work on that record. Nothing
 * in it is shared with another space but the server's key, the AI meter and the network ports.
 */
public final class Space implements AutoCloseable {

    final String id;
    final String title;
    final String organizerCodeHash;
    final Journal journal;
    final FeedbackStore feedback;
    final DigestBook digestBook;
    Engine engine;
    FairnessService fairness;
    DigestService digests;
    SummaryService summaries;
    CommentChecks checks;
    OffsiteCopy offsite; // null when the copy is off
    volatile String presence = new tn.fss.ferforge.messaging.PresenceEvent(java.util.List.of(), java.util.Map.of()).toJson(); // the latest picture of who is here, as JSON
    AnchorWorker anchors; // null when anchoring is off

    private Space(String id, String title, String organizerCodeHash, Journal journal, FeedbackStore feedback, DigestBook digestBook) {
        this.id = id;
        this.title = title;
        this.organizerCodeHash = organizerCodeHash;
        this.journal = journal;
        this.feedback = feedback;
        this.digestBook = digestBook;
    }

    /** Opens the files of a space's folder; the engine is built by {@link Spaces}, which knows how. */
    static Space files(String id, String title, String organizerCodeHash, Path dir) throws IOException {
        Files.createDirectories(dir);
        return new Space(id, title, organizerCodeHash, Journal.open(dir.resolve("journal.jsonl")),
                FeedbackStore.open(dir.resolve("feedback.jsonl")), DigestBook.open(dir.resolve("digests.jsonl")));
    }

    void services(AiHelpers helpers, Executor aiWorkers, FairnessService fairnessService) {
        this.fairness = fairnessService;
        this.digests = helpers == null ? DigestService.off() : DigestService.through(helpers, engine);
        this.summaries = helpers == null ? SummaryService.off() : SummaryService.through(helpers, fairness::lastReport);
        this.checks = new CommentChecks(engine::roundView, engine::publicKeyOf, helpers, aiWorkers).inSpace(id);
    }

    /** What a remote call needs from this space. */
    public tn.fss.ferforge.server.rmi.Routes.Target target() {
        return new tn.fss.ferforge.server.rmi.Routes.Target(id, engine, fairness, digests, summaries, checks, () -> presence);
    }

    public String id() {
        return id;
    }

    public String title() {
        return title;
    }

    public Engine engine() {
        return engine;
    }

    public Journal journal() {
        return journal;
    }

    public FairnessService fairness() {
        return fairness;
    }

    public DigestService digests() {
        return digests;
    }

    public SummaryService summaries() {
        return summaries;
    }

    public CommentChecks checks() {
        return checks;
    }

    @Override
    public void close() throws IOException {
        if (offsite != null) {
            offsite.close();
        }
        if (anchors != null) {
            anchors.close();
        }
        journal.close();
        feedback.close();
        digestBook.close();
    }
}
