package tn.fss.ferforge.server.rmi;

import java.util.Optional;
import tn.fss.ferforge.common.space.SpaceIds;
import tn.fss.ferforge.server.ai.CommentChecks;
import tn.fss.ferforge.server.ai.DigestService;
import tn.fss.ferforge.server.ai.SummaryService;
import tn.fss.ferforge.server.core.Engine;
import tn.fss.ferforge.server.fairness.FairnessService;

/** Which space (tenant) a remote call goes to. The server routes through every space; a test may give one. */
public interface Routes {

    /** What a call needs from one space. */
    record Target(String spaceId, Engine engine, FairnessService fairness, DigestService digests, SummaryService summaries,
                  CommentChecks checks, java.util.function.Supplier<String> presence) {

        public Target(String spaceId, Engine engine, FairnessService fairness, DigestService digests, SummaryService summaries,
                      CommentChecks checks) {
            this(spaceId, engine, fairness, digests, summaries, checks, () -> new tn.fss.ferforge.messaging.PresenceEvent(java.util.List.of(), java.util.Map.of()).toJson());
        }
    }

    Optional<Target> space(String spaceId);

    Target forJudgeCode(String code);

    Target forOrganizerCode(String code);

    /** One space only, the main one (tests and a server without other spaces). */
    static Routes single(Target main) {
        return new Routes() {
            @Override
            public Optional<Target> space(String spaceId) {
                return SpaceIds.MAIN.equals(SpaceIds.orMain(spaceId)) ? Optional.of(main) : Optional.empty();
            }

            @Override
            public Target forJudgeCode(String code) {
                return main;
            }

            @Override
            public Target forOrganizerCode(String code) {
                return main;
            }
        };
    }
}
