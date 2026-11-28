package dev.rightknight.analysis;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.bhlangonijr.chesslib.Board;
import dev.rightknight.analysis.DirectRelationEvents.Participant;
import dev.rightknight.analysis.PinEvents.*;
import dev.rightknight.model.attack.AttackDelta;
import dev.rightknight.model.attack.AttackSnapshot;
import dev.rightknight.model.attack.AttackSnapshot.Relation;
import dev.rightknight.service.AttackGraphCalculator;
import org.junit.jupiter.api.Test;

import java.util.List;

import static dev.rightknight.analysis.DirectRelationEvents.Status.*;
import static dev.rightknight.analysis.PinEvents.Kind.*;
import static dev.rightknight.analysis.PinEvents.Transition.*;
import static dev.rightknight.model.attack.AttackSnapshot.RelationKind.*;
import static org.junit.jupiter.api.Assertions.*;

class PinEventCalculatorTest {
    private static final String GAME54 = "r1bqk2r/pp2nppp/2n1p3/1BPpP3/1b6/2N2N2/PPP2PPP/R1BQK2R b KQkq - 4 7";
    private static final Id C3 = new Id("b4", "c3", "e1");

    private static class Fixture {
        final AttackGraphCalculator extractor = new AttackGraphCalculator();
        final Board board = new Board();
        final AttackSnapshot root;
        final DirectRelationEventCalculator.Position graph;

        Fixture(String fen) {
            board.loadFromFen(fen);
            root = extractor.snapshot(board);
            graph = DirectRelationEventCalculator.at(root, fen);
        }

        AttackDelta delta(String uci) {
            var copy = board.clone();
            var move = copy.legalMoves().stream().filter(m -> m.toString().equals(uci)).findFirst().orElseThrow();
            copy.doMove(move);
            return extractor.delta(root, move, copy);
        }

        DirectRelationEvents play(String uci) { return graph.calculate(uci, delta(uci)); }
    }

    private static Change change(DirectRelationEvents events, Id id) {
        return events.pins().changes().stream()
                .filter(c -> (c.before() == null ? c.after() : c.before()).id().equals(id)).findFirst().orElseThrow();
    }

    private static List<String> ids(List<Participant> pieces) {
        return pieces.stream().map(Participant::id).toList();
    }

    @Test
    void game54ReportsBothAbsolutePinsAndTheQueenBehindThePawn() {
        var f = new Fixture(GAME54);
        assertEquals(List.of(C3, new Id("b5", "c6", "e8"), new Id("d1", "d5", "d8")),
                f.graph.pins().pins().stream().map(Pin::id).toList());
        assertEquals(List.of(ABSOLUTE, ABSOLUTE, RELATIVE_CANDIDATE),
                f.graph.pins().pins().stream().map(Pin::kind).toList());
        var rootPin = f.graph.pins().pins().getFirst();
        assertEquals("SE", rootPin.direction());
        assertEquals(List.of("b4"), ids(rootPin.directAttackersOfBlocker()));
        assertTrue(ids(rootPin.defendedByBlocker()).contains("b5"));
        assertTrue(f.root.relations().contains(new Relation(DEFENCE, "c3", "b5")));

        var qa5 = f.play("d8a5");
        var persisted = change(qa5, C3);
        assertEquals(PERSISTED, persisted.transition());
        assertEquals(false, persisted.directPressureIncreased());
        assertEquals(true, persisted.batterySupportIncreased());
        assertEquals(List.of("b4"), ids(persisted.after().directAttackersOfBlocker()));
        var battery = persisted.batteries().after().getFirst();
        assertEquals("NW", battery.direction());
        assertEquals(List.of("b4", "d8"), ids(battery.pieces()));
        assertEquals("a5", battery.pieces().getLast().state().square());
        assertTrue(f.delta("d8a5").addedRelations().containsAll(List.of(
                new Relation(DEFENCE, "d8", "b4"), new Relation(ATTACK, "d8", "b5"))));
        var created = change(qa5, new Id("d8", "a2", "a1"));
        assertEquals(CREATED, created.transition());
        assertEquals(RELATIVE_CANDIDATE, created.after().kind());

        assertEquals(Removal.PINNER_MOVED, change(f.play("b4c5"), C3).removal());
        assertEquals(Removal.BLOCKER_CAPTURED, change(f.play("b4c3"), C3).removal());
    }

    @Test
    void afterTheActualQueenCaptureTheKnightCannotRecaptureOnB5() {
        var board = new Fixture(GAME54).board;
        for (var uci : List.of("d8a5", "h2h3")) {
            var m = board.legalMoves().stream().filter(move -> move.toString().equals(uci)).findFirst().orElseThrow();
            board.doMove(m);
        }
        var replies = new Fixture(board.getFen()).play("a5b5").pins().tactics().defenceReplies();
        var attempted = replies.stream().filter(r -> r.pin().equals(C3)).findFirst().orElseThrow();
        assertEquals("a5b5", attempted.captureUci());
        assertEquals("c3", attempted.from());
        assertEquals("b5", attempted.to());
        assertTrue(attempted.legalRecaptures().isEmpty());
    }

    @Test
    void alongTheFileTheSameRookStaysPinnedAndCanCaptureThePinner() {
        var f = new Fixture("4r2k/8/8/8/8/8/4R3/4K3 w - - 0 1");
        var id = new Id("e8", "e2", "e1");
        var along = change(f.play("e2e3"), id);
        assertEquals(PERSISTED, along.transition());
        assertEquals("e2", along.before().blocker().state().square());
        assertEquals("e3", along.after().blocker().state().square());
        assertEquals(Removal.PINNER_CAPTURED, change(f.play("e2e8"), id).removal());

        var capture = new Fixture("k7/8/8/4r2B/8/8/4Q3/4K3 b - - 0 1").play("e5h5");
        var reply = capture.pins().tactics().defenceReplies().getFirst();
        assertEquals("h5", reply.captured().id());
        assertEquals(List.of("e2h5"), reply.legalRecaptures());
    }

    @Test
    void distinguishesExtraDirectPressureFromBatterySupport() {
        var change = change(new Fixture("4r2k/8/8/7n/8/8/4N3/4K3 b - - 0 1").play("h5g3"),
                new Id("e8", "e2", "e1"));
        assertEquals(true, change.directPressureIncreased());
        assertEquals(false, change.batterySupportIncreased());
        assertEquals(List.of("e8", "h5"), ids(change.after().directAttackersOfBlocker()));
    }

    @Test
    void legalDepartureCanExposeAQueenOrAnUndefendedMinorOfTheSameValueAsTheBlocker() {
        for (var target : List.of("q", "b", "n", "r")) {
            var f = new Fixture(target + "6k/8/8/n7/8/8/8/R6K b - - 0 1");
            var pin = f.graph.pins().pins().getFirst();
            assertEquals(RELATIVE_CANDIDATE, pin.kind());
            assertEquals(Significance.UNKNOWN, pin.tacticalSignificance());
            assertTrue(pin.rearDefenders().isEmpty());
            var events = f.play("a5b7");
            var witness = events.pins().tactics().rearCaptures().getFirst();
            assertEquals(pin.id(), witness.pin());
            assertEquals(List.of("a5b7", "a1a8"), witness.capture().uci());
            int value = switch (target) { case "q" -> 9; case "r" -> 5; default -> 3; };
            assertEquals(value, pin.material().rear());
            assertEquals(value, witness.capture().materialDelta());
            assertTrue(witness.immediateRecaptures().isEmpty());
        }
    }

    @Test
    void departureWithCheckCanMakeTheApparentRearCaptureIllegal() {
        var f = new Fixture("b6k/8/8/n7/8/8/3K4/R7 b - - 0 1");
        var events = f.play("a5b3");
        assertEquals(Removal.BLOCKER_MOVED, change(events, new Id("a1", "a5", "a8")).removal());
        assertEquals(AVAILABLE, events.pins().tactics().status());
        assertTrue(events.pins().tactics().rearCaptures().isEmpty());
    }

    @Test
    void defendedMinorGivesAnUnprofitableCaptureOnTheSpecifiedLine() {
        var f = new Fixture("br6/7k/8/n7/8/8/8/Q6K b - - 0 1");
        var pin = f.graph.pins().pins().getFirst();
        assertEquals(List.of("b8"), ids(pin.rearDefenders()));
        var witness = f.play("a5b7").pins().tactics().rearCaptures().getFirst();
        assertEquals(new Line(List.of("a5b7", "a1a8"), 3), witness.capture());
        assertEquals(List.of(new Line(List.of("a5b7", "a1a8", "b8a8"), -6)), witness.immediateRecaptures());
        assertEquals(Significance.UNKNOWN, pin.tacticalSignificance());
    }

    @Test
    void stopsAtTheFirstTwoOccupiedSquaresAndMatchesReplacementById() {
        var blocked = new Fixture("q6k/8/p7/n7/8/8/8/R6K b - - 0 1");
        assertTrue(blocked.graph.pins().pins().isEmpty());
        var friendly = new Fixture("q6k/8/8/n7/8/P7/8/R6K b - - 0 1");
        assertTrue(friendly.graph.pins().pins().isEmpty());
        var along = new Fixture(GAME54).play("c8d7");
        assertEquals(Removal.LINE_INTERRUPTED, change(along, new Id("b5", "c6", "e8")).removal());
        var replacement = change(along, new Id("b5", "c6", "c8"));
        assertEquals(CREATED, replacement.transition());
        assertEquals("d7", replacement.after().rear().state().square());
    }

    @Test
    void oldGraphVersionsPreserveGeometryAndMissingLayersRemainUnknown() throws Exception {
        var f = new Fixture(GAME54);
        var d = f.delta("d8a5");
        var root = new AttackSnapshot(1, List.of(ATTACK), f.root.pieces(),
                f.root.relations().stream().filter(r -> r.kind() == ATTACK).toList(), null, null);
        var delta = new AttackDelta(1, d.moveUci(), d.pieceChanges(),
                d.addedRelations().stream().filter(r -> r.kind() == ATTACK).toList(),
                d.removedRelations().stream().filter(r -> r.kind() == ATTACK).toList(), null, null, null, null);
        var historical = DirectRelationEventCalculator.at(root, null);
        assertEquals(AVAILABLE, historical.pins().status());
        assertNull(historical.pins().pins().getFirst().defendedByBlocker());
        var events = historical.calculate(d.moveUci(), delta).pins();
        assertEquals(AVAILABLE, events.status());
        assertEquals(MISSING_DATA, events.batterySupportStatus());
        assertEquals(MISSING_DATA, events.tactics().status());
        assertEquals(MISSING_DATA, historical.calculate("d8a5", null).pins().status());
        assertEquals(INCOMPATIBLE_DATA, historical.calculate("b4c5", delta).pins().status());
        assertEquals(INCOMPATIBLE_DATA, historical.calculate("d8a5", d).pins().status());
        assertEquals(MISSING_DATA, DirectRelationEventCalculator.at(null, GAME54).pins().status());
        assertEquals(INCOMPATIBLE_DATA, DirectRelationEventCalculator.at(root, new Board().getFen())
                .calculate(d.moveUci(), delta).pins().tactics().status());

        var v2 = new AttackSnapshot(2, f.root.calculatedKinds(), f.root.pieces(), f.root.relations(),
                f.root.squareControl(), null);
        var d2 = new AttackDelta(2, d.moveUci(), d.pieceChanges(), d.addedRelations(), d.removedRelations(),
                d.addedControls(), d.removedControls(), null, null);
        var oldWithFen = DirectRelationEventCalculator.at(v2, GAME54);
        assertEquals(f.graph.pins(), oldWithFen.pins());
        assertEquals(MISSING_DATA, oldWithFen.calculate(d.moveUci(), d2).pins().batterySupportStatus());
        assertEquals(AVAILABLE, oldWithFen.calculate(d.moveUci(), d2).pins().tactics().status());

        var json = new ObjectMapper();
        var oldEvents = json.readValue("""
                {"moveUci":"d8a5","status":"AVAILABLE","calculatedKinds":["ATTACK"],"targets":[]}
                """, DirectRelationEvents.class);
        assertEquals(MISSING_DATA, oldEvents.pins().status());
        var oldRoot = json.readValue("{\"ply\":14}", DecisionProfile.RootPosition.class);
        assertEquals(MISSING_DATA, oldRoot.pins().status());
    }
}
