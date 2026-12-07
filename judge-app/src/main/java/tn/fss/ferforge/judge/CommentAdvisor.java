package tn.fss.ferforge.judge;

import java.rmi.RemoteException;
import java.util.UUID;
import tn.fss.ferforge.common.crypto.ClientIdentity;
import tn.fss.ferforge.common.dto.CheckAnswer;
import tn.fss.ferforge.common.dto.CheckRequest;
import tn.fss.ferforge.common.rmi.AiService;
import tn.fss.ferforge.common.score.CheckPayload;

/**
 * Asks the server's AI helper whether a comment fits its mark (design F14 a). The same signed request
 * is sent again until the answer is there, because the model may think longer than one remote call
 * may last. Whatever happens, the result is one line of advice: the judge can always send.
 */
final class CommentAdvisor {

    static final long PAUSE_MILLIS = 1_000;
    static final int MOST_ASKS = 130; // a little over the server's limit of 120 s for the model

    /** Finds the service; it is looked up for each check, so a restarted server is found again. */
    @FunctionalInterface
    interface LookUp {
        AiService lookUp() throws Exception;
    }

    @FunctionalInterface
    interface Pause {
        void millis(long millis) throws InterruptedException;
    }

    private final LookUp lookUp;
    private final ClientIdentity identity;
    private final Pause pause;

    CommentAdvisor(LookUp lookUp, ClientIdentity identity, Pause pause) {
        this.lookUp = lookUp;
        this.identity = identity;
        this.pause = pause;
    }

    /** One line for the screen. Blocks until the answer is there: never call it on the screen thread. */
    String advise(String nonce, String criterionId, int markTenths, String comment) {
        if (identity.id().isEmpty()) {
            return "Enroll first";
        }
        CheckRequest request = CheckPayload.sign(identity.privateKey(), identity.id().get(), UUID.randomUUID().toString(), criterionId,
                markTenths, comment, nonce);
        try {
            AiService service = lookUp.lookUp();
            for (int ask = 0; ask < MOST_ASKS; ask++) {
                CheckAnswer answer = service.checkComment(identity.spaceId(), request);
                switch (answer.state()) {
                    case CheckAnswer.WORKING -> pause.millis(PAUSE_MILLIS);
                    case CheckAnswer.READY -> {
                        return (answer.consistent() ? "AI: the comment fits the mark. " : "AI: the comment may not fit the mark. ")
                                + answer.text();
                    }
                    case CheckAnswer.REFUSED -> {
                        return "Not checked: " + answer.text();
                    }
                    default -> {
                        return "No AI advice: " + answer.text() + ". You can send as usual.";
                    }
                }
            }
            return "No AI advice: no answer in time. You can send as usual.";
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "No AI advice: stopped";
        } catch (RemoteException | javax.naming.NamingException e) {
            return "No AI advice: the server does not answer. You can send as usual.";
        } catch (Exception e) {
            return "No AI advice: " + e.getClass().getSimpleName() + ". You can send as usual.";
        }
    }
}
