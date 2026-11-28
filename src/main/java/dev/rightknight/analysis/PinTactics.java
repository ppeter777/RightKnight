package dev.rightknight.analysis;

import com.github.bhlangonijr.chesslib.*;
import com.github.bhlangonijr.chesslib.move.Move;
import dev.rightknight.analysis.PinEvents.*;
import dev.rightknight.model.attack.AttackSnapshot;
import dev.rightknight.model.attack.AttackSnapshot.PieceState;

import java.util.*;

import static dev.rightknight.analysis.DirectRelationEvents.Status.AVAILABLE;
import static dev.rightknight.analysis.LegalPosition.square;
import static dev.rightknight.model.attack.AttackSnapshot.RelationKind.DEFENCE;

/** Bounded, legal lines from the real FEN, with its turn, castling rights and en passant square. */
final class PinTactics {
    static TacticalEvidence check(LegalPosition.Branch legal, AttackSnapshot root, Position pins, Map<String, PieceState> after) {
        if (legal.status() != AVAILABLE) return TacticalEvidence.unavailable(legal.status());
        var move = legal.move();
        var branch = legal.after();
        List<DefenceReply> defences = new ArrayList<>();
        List<RearCapture> captures = new ArrayList<>();
        var replies = branch.legalMoves();
        for (var pin : pins.pins()) {
            if (pin.kind() == Kind.ABSOLUTE) {
                defenceReply(pin, move, replies, after).ifPresent(defences::add);
            } else if (square(pin.blocker().state().square()) == move.getFrom()) {
                var pinner = after.get(pin.pinner().id());
                var rear = after.get(pin.rear().id());
                if (pinner == null || rear == null) continue;
                replies.stream().filter(r -> r.getFrom() == square(pinner.square()) && r.getTo() == square(rear.square()))
                        .forEach(r -> captures.add(rearCapture(pin, legal, r)));
            }
        }
        return new TacticalEvidence(AVAILABLE, root.calculatedKinds().contains(DEFENCE) ? List.copyOf(defences) : null,
                List.copyOf(captures));
    }

    private static Optional<DefenceReply> defenceReply(Pin pin, Move capture, List<Move> replies,
                                                       Map<String, PieceState> after) {
        if (pin.defendedByBlocker() == null) return Optional.empty();
        // Ordinary captures land on the previously defended piece, whose ID disappears.
        for (var target : pin.defendedByBlocker()) {
            if (after.containsKey(target.id()) || square(target.state().square()) != capture.getTo()) continue;
            String from = pin.blocker().state().square();
            var legal = replies.stream().filter(r -> r.getFrom() == square(from) && r.getTo() == capture.getTo())
                    .map(Move::toString).sorted().toList();
            return Optional.of(new DefenceReply(pin.id(), target, capture.toString(), from, target.state().square(), legal));
        }
        return Optional.empty();
    }

    private static RearCapture rearCapture(Pin pin, LegalPosition.Branch legal, Move capture) {
        var side = pin.pinner().state().color();
        int initial = balance(legal.before(), side);
        var captured = legal.after().clone();
        captured.doMove(capture);
        var line = new Line(List.of(legal.move().toString(), capture.toString()), balance(captured, side) - initial);
        List<Line> recaptures = new ArrayList<>();
        for (var recapture : captured.legalMoves()) {
            if (recapture.getTo() != capture.getTo()) continue;
            captured.doMove(recapture);
            recaptures.add(new Line(List.of(legal.move().toString(), capture.toString(), recapture.toString()),
                    balance(captured, side) - initial));
            captured.undoMove();
        }
        recaptures.sort(Comparator.comparing(l -> l.uci().getLast()));
        return new RearCapture(pin.id(), line, List.copyOf(recaptures));
    }

    private static int balance(Board position, Side side) {
        int total = 0;
        for (var piece : Piece.values()) {
            if (piece == Piece.NONE || piece.getPieceType() == PieceType.KING) continue;
            int value = ValuableAttackEvents.value(piece.getPieceType()) * Long.bitCount(position.getBitboard(piece));
            total += piece.getPieceSide() == side ? value : -value;
        }
        return total;
    }
}
