package tn.fss.ferforge.server.offsite;

import java.util.List;

/** The off-site copy as the server sees it (design N3, N7); Neon behind JDBC in production. */
public interface OffsiteStore {

    /** One record line, with its position and fingerprint. */
    record RecordLine(long position, String hash, String line) {}

    /** The words of one score. */
    record CommentLine(String scoreId, String line) {}

    /** The position after the last record the copy holds (0 when it is empty). */
    long nextPosition() throws Exception;

    /**
     * Stores the records and comments in one transaction. A record or comment already there with the
     * same content is skipped; one with another content is an {@link OffsiteMismatch}, and nothing of
     * this batch is kept.
     */
    void write(List<RecordLine> records, List<CommentLine> comments) throws Exception;

    /** Every record line, in order (for the restore). */
    List<String> recordLines() throws Exception;

    /** Every comment line (for the restore). */
    List<String> commentLines() throws Exception;

    /** Every comment line with its score id, as stored (an encrypted line is read back by its id). */
    default List<CommentLine> commentRows() throws Exception {
        List<CommentLine> rows = new java.util.ArrayList<>();
        for (String line : commentLines()) {
            rows.add(new CommentLine((String) tn.fss.ferforge.common.json.CanonicalJson.read(line).get("scoreId"), line));
        }
        return rows;
    }

    /** The copy holds something other than this server's record: stop copying and say so. */
    final class OffsiteMismatch extends Exception {
        public OffsiteMismatch(String message) {
            super(message);
        }
    }
}
