package tn.fss.ferforge.server.offsite;

import java.util.ArrayList;
import java.util.List;

/**
 * The off-site copy with every line encrypted on the server before it is sent (design N3, N7). The
 * database sees each record's position and chain fingerprint (already public: the fingerprints are
 * anchored on Hedera) and each comment's score id, never a team, a mark, a judge id or a word.
 */
public final class EncryptedOffsiteStore implements OffsiteStore {

    private final OffsiteStore inner;
    private final OffsiteCrypto crypto;

    public EncryptedOffsiteStore(OffsiteStore inner, OffsiteCrypto crypto) {
        this.inner = inner;
        this.crypto = crypto;
    }

    @Override
    public long nextPosition() throws Exception {
        return inner.nextPosition();
    }

    @Override
    public void write(List<RecordLine> records, List<CommentLine> comments) throws Exception {
        List<RecordLine> sealedRecords = new ArrayList<>();
        for (RecordLine r : records) {
            sealedRecords.add(new RecordLine(r.position(), r.hash(), crypto.record(r.position(), r.line())));
        }
        List<CommentLine> sealedComments = new ArrayList<>();
        for (CommentLine w : comments) {
            sealedComments.add(new CommentLine(w.scoreId(), crypto.comment(w.scoreId(), w.line())));
        }
        inner.write(sealedRecords, sealedComments);
    }

    /** The records in order; positions start at 0 with no gap, as the copy writes them. */
    @Override
    public List<String> recordLines() throws Exception {
        List<String> stored = inner.recordLines();
        List<String> plain = new ArrayList<>(stored.size());
        for (int i = 0; i < stored.size(); i++) {
            plain.add(crypto.openRecord(i, stored.get(i)));
        }
        return plain;
    }

    @Override
    public List<String> commentLines() throws Exception {
        List<String> plain = new ArrayList<>();
        for (CommentLine row : inner.commentRows()) {
            plain.add(crypto.openComment(row.scoreId(), row.line()));
        }
        return plain;
    }
}
