package tn.fss.ferforge.server.ai;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.function.Function;
import java.util.function.Supplier;
import tn.fss.ferforge.common.dto.CheckAnswer;
import tn.fss.ferforge.common.dto.CheckRequest;
import tn.fss.ferforge.common.dto.Criterion;
import tn.fss.ferforge.common.dto.RoundView;
import tn.fss.ferforge.common.score.CheckPayload;
import tn.fss.ferforge.server.core.CallLimit;
import tn.fss.ferforge.server.core.Clock;

/**
 * The judges' comment checks (design F14 a; threat model T70). A request is checked like an
 * evaluation (an open round and its nonce, a criterion and a mark of its grid, an enrolled judge's
 * signature) before any money is spent. Then the model works on another thread while the judge's
 * app asks again. A repeat gets the same answer; each judge has one check at work at a time. Each
 * judge also has an allowance of asks, counted after the signature check (threat model T76).
 */
public final class CommentChecks {

    static final int MAX_COMMENT = 1_000;
    static final String TOO_OFTEN = "too many checks from this judge; wait a moment";
    private static final int REMEMBERED = 2_000;

    private final Supplier<RoundView> round;
    private final Function<String, Optional<String>> keyOfJudge;
    private final AiHelpers helpers; // null when no model is set up
    private final Executor workers;
    private final CallLimit calls;
    private String userPrefix = ""; // "space/" outside the main space: judge ids repeat across spaces, the AI caps do not
    private final Set<String> working = new HashSet<>(); // judges with a check at work
    private final Map<String, CheckAnswer> answers = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, CheckAnswer> eldest) {
            return size() > REMEMBERED;
        }
    };

    public CommentChecks(Supplier<RoundView> round, Function<String, Optional<String>> keyOfJudge, AiHelpers helpers, Executor workers) {
        this(round, keyOfJudge, helpers, workers, CallLimit.forChecks(Clock.SYSTEM));
    }

    public CommentChecks(Supplier<RoundView> round, Function<String, Optional<String>> keyOfJudge, AiHelpers helpers, Executor workers,
                         CallLimit calls) {
        this.round = round;
        this.keyOfJudge = keyOfJudge;
        this.helpers = helpers;
        this.workers = workers;
        this.calls = calls;
    }

    /** Counts this space's judges apart from another space's judges with the same ids in the AI caps. */
    public CommentChecks inSpace(String spaceId) {
        userPrefix = tn.fss.ferforge.common.space.SpaceIds.MAIN.equals(spaceId) ? "" : spaceId + "/";
        return this;
    }

    public CheckAnswer check(CheckRequest r) {
        if (helpers == null) {
            return CheckAnswer.off("the AI helper is not set up on this server");
        }
        if (r == null || r.judgeId() == null || r.requestId() == null || r.criterionId() == null || r.comment() == null
                || r.nonce() == null || r.signature() == null || r.judgeId().length() > 64 || r.requestId().length() > 64) {
            return CheckAnswer.refused("malformed request");
        }
        if (r.comment().isBlank() || r.comment().length() > MAX_COMMENT) {
            return CheckAnswer.refused("write a comment of at most " + MAX_COMMENT + " characters first");
        }
        RoundView view = round.get();
        if (!view.open() || view.grid() == null || !r.nonce().equals(view.nonce())) {
            return CheckAnswer.refused("no such round is open");
        }
        Optional<Criterion> criterion = view.grid().criterion(r.criterionId());
        if (criterion.isEmpty() || r.markTenths() < 0 || r.markTenths() > criterion.get().maxTenths()) {
            return CheckAnswer.refused("no such criterion or mark in the grid");
        }
        Optional<String> key = keyOfJudge.apply(r.judgeId());
        if (key.isEmpty() || !CheckPayload.verify(r, key.get())) {
            return CheckAnswer.refused("unknown judge or bad signature");
        }
        if (!calls.tryCall(r.judgeId())) {
            return CheckAnswer.refused(TOO_OFTEN);
        }
        String id = CheckPayload.fingerprint(r);
        synchronized (this) {
            CheckAnswer known = answers.get(id);
            if (known != null) {
                return known;
            }
            if (!working.add(r.judgeId())) {
                return CheckAnswer.refused("your earlier check is still at work");
            }
            answers.put(id, CheckAnswer.working());
        }
        try {
            workers.execute(() -> finish(id, r, criterion.get()));
        } catch (RuntimeException e) { // the server is stopping, or too many checks wait already
            done(id, r.judgeId(), CheckAnswer.off("the AI helper is busy"));
        }
        synchronized (this) {
            return answers.getOrDefault(id, CheckAnswer.working());
        }
    }

    private void finish(String id, CheckRequest r, Criterion criterion) {
        CheckAnswer answer = CheckAnswer.off("the AI helper failed");
        try {
            AiHelpers.CommentCheck c = helpers.checkComment(id, userPrefix + r.judgeId(), criterion.label(), r.markTenths(), criterion.maxTenths(),
                    r.comment());
            answer = c.available() ? CheckAnswer.ready(c.consistent(), c.reason()) : CheckAnswer.off(c.reason());
        } finally {
            done(id, r.judgeId(), answer);
        }
    }

    private synchronized void done(String id, String judgeId, CheckAnswer answer) {
        answers.put(id, answer);
        working.remove(judgeId);
    }
}
