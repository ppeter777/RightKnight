package dev.rightknight.analysis;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.bhlangonijr.chesslib.Board;
import com.github.bhlangonijr.chesslib.Side;
import dev.rightknight.analysis.LineAccess.*;
import dev.rightknight.model.attack.AttackDelta;
import dev.rightknight.model.attack.AttackSnapshot;
import dev.rightknight.service.AttackGraphCalculator;
import org.junit.jupiter.api.Test;

import java.util.List;

import static dev.rightknight.analysis.DirectRelationEvents.Status.*;
import static dev.rightknight.analysis.LineAccess.FileState.*;
import static org.junit.jupiter.api.Assertions.*;

class LineAccessTest {
    private static final String PLY60 = "3r4/1b2k3/p1p1ppp1/3R3p/1PRP3P/5P2/1PN3P1/6K1 b - - 0 30";

    private static class Fixture {
        final Board board = new Board();
        final AttackGraphCalculator extractor = new AttackGraphCalculator();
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

        DirectRelationEvents events(String pv) {
            String uci = pv.split(" ")[0];
            return graph.calculate(uci, delta(uci), pv);
        }
    }

    private static Access access(MoveUse move, String line) {
        return move.access().stream().filter(a -> a.line().equals(line)).findFirst().orElseThrow();
    }

    @Test
    void game55ThreeCapturesShareOneRoot() {
        var f = new Fixture(PLY60);
        var root = f.graph.lines();
        assertEquals(8, root.files().size());
        assertEquals(HALF_OPEN_FOR_WHITE, root.files().get("c"));
        assertEquals(HALF_OPEN_FOR_BLACK, root.files().get("d"));
        assertEquals(HALF_OPEN_FOR_WHITE, root.files().get("e"));
        var c = f.events("c6d5 c4c7 d8d7").lineAccess();
        assertEquals(List.of(new FileChange("c", HALF_OPEN_FOR_WHITE, OPEN),
                new FileChange("d", HALF_OPEN_FOR_BLACK, PAWNS_OF_BOTH_COLORS)), c.fileChanges());
        var intrusion = c.uses().immediate().stream().filter(m -> m.uci().equals("c4c7")).findFirst().orElseThrow();
        assertEquals("c4", intrusion.piece().id());
        assertTrue(intrusion.givesCheck() && intrusion.entersSeventhRank());
        assertEquals(Kind.ALONG_LINE, access(intrusion, "c1-c8").kind());
        assertEquals(List.of("c6d5", "c4c7", "d8d7"), c.uses().savedPv().uci());
        assertTrue(c.lines().get("a8-h1").after().emptySegments().contains(new Segment("c6", "c6", "b7", "c6")));
        assertTrue(c.squares().stream().anyMatch(s -> s.square().equals("d5") && s.after().id().equals("c6")));
        var e = f.events("e6d5 c4c3 e7d6 c2e1 d8b8 e1d3 b7c8").lineAccess();
        assertEquals(List.of(new FileChange("d", HALF_OPEN_FOR_BLACK, PAWNS_OF_BOTH_COLORS),
                new FileChange("e", HALF_OPEN_FOR_WHITE, OPEN)), e.fileChanges());
        assertTrue(e.lines().get("e1-e8").after().obstacles().stream().anyMatch(p -> p.id().equals("e7")));
        assertEquals(Side.WHITE, e.uses().nextToMove());
        assertTrue(e.uses().immediate().stream().allMatch(m -> m.piece().state().color() == Side.WHITE));
        var transfer = e.uses().savedPv().witnesses().stream().filter(w -> w.move().uci().equals("b7c8")).findFirst().orElseThrow();
        assertEquals(3, transfer.sideMoves());
        assertEquals(6, transfer.afterPly());
        assertEquals("b7", transfer.move().piece().id());
        assertEquals("h3", access(transfer.move(), "c8-h3").forward().lastEmptySquare());
        var rook = f.events("d8d5").lineAccess();
        assertTrue(rook.fileChanges().isEmpty());
        for (String file : List.of("c1-c8", "e1-e8")) {
            assertEquals(root.lines().get(file).obstacles(), rook.lines().get(file).after().obstacles());
        }
        assertEquals("d8", rook.uses().rootMove().getFirst().piece().id());
    }

    @Test
    void independentRac1CandidateDoublesRooksOnTheExistingHalfOpenFile() {
        var f = new Fixture("r7/pbr2k2/2p1ppp1/2R4p/3P3P/1P6/1P3PP1/R3N1K1 w - - 0 25");
        assertEquals(HALF_OPEN_FOR_WHITE, f.graph.lines().files().get("c"));
        var events = f.events("a1c1");
        var data = events.lineAccess();
        assertTrue(data.fileChanges().isEmpty());
        var use = data.uses().rootMove().getFirst();
        assertEquals("a1", use.piece().id());
        var file = access(use, "c1-c8");
        assertEquals(Kind.ENTRY, file.kind());
        assertEquals(new Contact(ContactKind.DOUBLED_ROOKS, "c5"), file.forward().stop());
        var line = data.lines().get("c1-c8");
        assertEquals(List.of("a1", "c5", "c7"), line.after().onLineIds());
        assertTrue(line.batteryChangeIndices().stream().map(events.batteries().changes()::get)
                .anyMatch(b -> b.square().equals("c6") && b.side() == Side.WHITE));
    }

    @Test
    void openedBishopRayPointsToTheExistingDiscoveredAttack() {
        var f = new Fixture("rnbqk2r/pp3pbp/4pnp1/3P4/3P4/1QN2N2/PP3PPP/R1B1KB1R b KQkq - 0 8");
        var events = f.events("f6d5");
        var line = events.lineAccess().lines().get("a1-h8");
        assertTrue(line.after().emptySegments().contains(new Segment("e5", "f6", "d4", "g7")));
        assertEquals(1, line.discoveredAttackIndices().size());
        var attack = events.discoveredAttacks().added().get(line.discoveredAttackIndices().getFirst());
        assertEquals(List.of("g7", "f6", "d4"), List.of(attack.attacker().id(), attack.mover().id(), attack.target().id()));
    }

    @Test
    void lastPawnOfEachColorIncludesEpPromotionAndNonPawnCaptures() {
        var doubled = new Fixture("7k/2p5/2p5/3N4/8/8/8/7K b - - 0 1").events("c6d5").lineAccess();
        assertEquals(List.of(new FileChange("d", OPEN, HALF_OPEN_FOR_WHITE)), doubled.fileChanges());
        var ep = new Fixture("7k/8/8/3pP3/8/8/8/7K w - d6 0 1").events("e5d6").lineAccess();
        assertEquals(List.of(new FileChange("d", HALF_OPEN_FOR_WHITE, HALF_OPEN_FOR_BLACK),
                new FileChange("e", HALF_OPEN_FOR_BLACK, OPEN)), ep.fileChanges());
        assertEquals(List.of("d5", "d6", "e5"), ep.squares().stream().map(SquareChange::square).toList());
        var promotion = new Fixture("1r5k/P7/8/8/8/8/8/7K w - - 0 1").events("a7b8b").lineAccess();
        assertEquals(List.of(new FileChange("a", HALF_OPEN_FOR_BLACK, OPEN)), promotion.fileChanges());
        assertTrue(promotion.lines().get("b8-h2").after().onLineIds().contains("a7"));
        var capture = new Fixture("7k/p7/8/8/8/8/8/R6K w - - 0 1").events("a1a7").lineAccess();
        assertEquals(List.of(new FileChange("a", HALF_OPEN_FOR_WHITE, OPEN)), capture.fileChanges());
        var quiet = new Fixture("7k/8/2p5/8/2R5/8/2P5/7K w - - 0 1");
        assertEquals(PAWNS_OF_BOTH_COLORS, quiet.graph.lines().files().get("c"));
        assertTrue(quiet.graph.lines().lines().get("c1-c8").emptySegments().contains(new Segment("c5", "c5", "c4", "c6")));
    }

    @Test
    void accessRequiresARightColoredSliderAndARealLegalMove() {
        var noUser = new Fixture("7k/8/4p3/3N4/8/8/5B2/7K b - - 0 1").events("e6d5").lineAccess();
        var file = noUser.lines().get("e1-e8");
        assertTrue(file.after().onLineIds().isEmpty() && file.after().geometricEntries().isEmpty());
        assertTrue(noUser.lines().get("c8-h3").after().geometricEntries().isEmpty());
        var pinned = new Fixture("4r2k/2p5/8/8/8/8/4R3/4K3 b - - 0 1").events("c7c6").lineAccess();
        assertTrue(pinned.lines().get("c1-c8").after().geometricEntries().stream()
                .anyMatch(e -> e.piece().id().equals("e2") && e.squares().contains("c2")));
        assertFalse(pinned.uses().immediate().stream().anyMatch(m -> m.uci().equals("e2c2")));
    }

    @Test
    void pvKeepsTheRooksIdentityThroughCastlingAndPromotion() {
        var castle = new Fixture("4k2r/8/8/8/8/8/5P2/4K3 w k - 0 1")
                .events("f2f3 e8g8 e1d2 f8f3").lineAccess().uses().savedPv();
        assertEquals(AVAILABLE, castle.status());
        assertEquals(List.of("h8", "h8"), castle.witnesses().stream().map(w -> w.move().piece().id()).toList());
        assertEquals("f8", castle.witnesses().getLast().move().piece().state().square());
        var promotion = new Fixture("7k/P7/8/8/8/8/8/7K w - - 0 1")
                .events("a7a8r h8g7 a8b8 g7h6 b8b7").lineAccess().uses().savedPv();
        assertEquals(AVAILABLE, promotion.status());
        var rook = promotion.witnesses().stream().filter(w -> w.move().uci().equals("b8b7")).findFirst().orElseThrow();
        assertEquals("a7", rook.move().piece().id());
        assertEquals("b8", rook.move().piece().state().square());
        var pressure = new Fixture("7k/p7/8/8/8/8/8/1R5K w - - 0 1").events("b1a1").lineAccess();
        assertEquals(new Contact(ContactKind.ISOLATED_PAWN_PRESSURE, "a7"),
                access(pressure.uses().rootMove().getFirst(), "a1-a8").forward().stop());
    }

    @Test
    void incompleteSourcesDoNotTurnAnUnknownResultIntoAKnownAbsence() throws Exception {
        var f = new Fixture(PLY60);
        var d = f.delta("e6d5");
        assertEquals(MISSING_DATA, f.graph.calculate("e6d5", null).lineAccess().status());
        assertEquals(INCOMPATIBLE_DATA, f.graph.calculate("c6d5", d).lineAccess().status());
        assertEquals(MISSING_DATA, f.graph.calculate("e6d5", d).lineAccess().uses().savedPv().status());
        for (String pv : List.of("c6d5 c4c7", "e6d5 c4c3 b7b8")) {
            var uses = f.graph.calculate("e6d5", d, pv).lineAccess().uses();
            assertEquals(AVAILABLE, uses.status());
            assertEquals(INCOMPATIBLE_DATA, uses.savedPv().status());
            assertTrue(uses.savedPv().witnesses().isEmpty());
        }
        var v1 = new AttackSnapshot(1, f.root.calculatedKinds(), f.root.pieces(), f.root.relations(), null, null);
        var delta = new AttackDelta(1, d.moveUci(), d.pieceChanges(), d.addedRelations(), d.removedRelations(), null, null, null, null);
        var historical = DirectRelationEventCalculator.at(v1, null).calculate("e6d5", delta).lineAccess();
        assertEquals(AVAILABLE, historical.status());
        assertEquals(MISSING_DATA, historical.geometricEntryStatus());
        assertEquals(MISSING_DATA, historical.uses().status());
        var old = new ObjectMapper().readValue("{\"ply\":60}", DecisionProfile.RootPosition.class);
        assertEquals(MISSING_DATA, old.lineAccess().status());
    }
}
