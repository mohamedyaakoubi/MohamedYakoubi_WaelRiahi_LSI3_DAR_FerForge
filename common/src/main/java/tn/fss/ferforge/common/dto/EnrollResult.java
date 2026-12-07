package tn.fss.ferforge.common.dto;

import java.io.Serializable;
import tn.fss.ferforge.common.space.SpaceIds;

/**
 * Answer to an enrollment request: the judge id bound to the key and the space the code belongs
 * to, or a reason for refusal. A client keeps the space and names it in every later call.
 */
public record EnrollResult(boolean accepted, String judgeId, String reason, String spaceId) implements Serializable {

    public EnrollResult(boolean accepted, String judgeId, String reason) {
        this(accepted, judgeId, reason, SpaceIds.MAIN);
    }

    public EnrollResult {
        spaceId = SpaceIds.orMain(spaceId);
    }

    public EnrollResult inSpace(String space) {
        return new EnrollResult(accepted, judgeId, reason, space);
    }
}
