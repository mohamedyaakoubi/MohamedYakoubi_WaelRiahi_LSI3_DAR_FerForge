package tn.fss.ferforge.common.security;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InvalidClassException;
import java.io.ObjectInputFilter;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import tn.fss.ferforge.common.dto.BonusItem;
import tn.fss.ferforge.common.dto.CommandResult;
import tn.fss.ferforge.common.dto.Criterion;
import tn.fss.ferforge.common.dto.EnrollResult;
import tn.fss.ferforge.common.dto.Feedback;
import tn.fss.ferforge.common.dto.Grid;
import tn.fss.ferforge.common.dto.Receipt;
import tn.fss.ferforge.common.dto.RoundView;
import tn.fss.ferforge.common.dto.SignedCommand;
import tn.fss.ferforge.common.dto.SignedScore;
import tn.fss.ferforge.common.dto.SystemItem;
import tn.fss.ferforge.common.dto.TeamView;

/**
 * Threat model T1, other side of the coin: every value type that crosses RMI must pass the
 * allow-list, or the call fails at run time. Names every refused class on failure.
 */
class ValueTypesPassFilterTest {

    static Grid grid() {
        return new Grid("g", "Grid", Grid.PEER, List.of(new Criterion("a", "A", "A fr", 30, 5), new Criterion("b", "B", "B fr", 20, 5)),
                List.of(new BonusItem("x", "X", "X fr")), 20, 10, List.of(new SystemItem("deadline", "D", "D fr", 10)), true, true);
    }

    static Stream<Object> valueTypes() {
        return Stream.of(
                grid(),
                new RoundView("R1", List.of(new TeamView("team-A", "Team A"), new TeamView("team-B", "Team B")), true,
                        600_000, "nonce", "key", grid()),
                new RoundView("R1", List.of(new TeamView("team-A", "Team A")), false, 0, "nonce", "key", grid()),
                RoundView.none("key"),
                new Receipt("s-1", true, "", 3, "abc", 1_000, new byte[64]),
                Receipt.rejected("s-1", "round closed"),
                new EnrollResult(true, "judge-1", ""),
                new SignedScore("s-1", "R1", "team-A", "judge-1", Map.of("a", 25, "b", 10),
                        new Feedback(Map.of("b", "Too short."), "Works.", "Improve.", Map.of("x", "Because.")), "nonce", new byte[64]),
                new SignedScore("s-2", "R1", "team-A", "judge-1", Map.of("a", 25), Feedback.none(), "nonce", new byte[64]),
                new SignedCommand("status", "{}", 1, new byte[64]),
                CommandResult.done("2 codes issued", Map.of("judge-1", "CODE-1", "judge-2", "CODE-2")),
                CommandResult.refused("no event yet"));
    }

    @ParameterizedTest
    @MethodSource("valueTypes")
    void passesTheAllowList(Object value) throws Exception {
        var bytes = new ByteArrayOutputStream();
        try (var out = new ObjectOutputStream(bytes)) {
            out.writeObject(value);
        }
        List<String> refused = new ArrayList<>();
        ObjectInputFilter project = SerialFilters.filter();
        ObjectInputFilter recording = info -> {
            ObjectInputFilter.Status status = project.checkInput(info);
            if (status == ObjectInputFilter.Status.REJECTED) {
                refused.add(info.serialClass() == null ? "(limit: depth " + info.depth() + ", refs " + info.references()
                        + ", bytes " + info.streamBytes() + ", array " + info.arrayLength() + ")" : info.serialClass().getName());
            }
            return status;
        };
        try (var in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            in.setObjectInputFilter(recording);
            in.readObject();
        } catch (InvalidClassException expectedWhenRefused) {
            // the list below says what was refused
        }
        assertEquals(List.of(), refused, "refused while reading " + value.getClass().getSimpleName());
    }
}
