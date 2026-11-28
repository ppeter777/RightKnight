package dev.rightknight.analysis;

import com.github.bhlangonijr.chesslib.*;
import com.github.bhlangonijr.chesslib.move.Move;
import dev.rightknight.analysis.DirectRelationEvents.Status;
import dev.rightknight.analysis.PinEvents.*;
import dev.rightknight.model.attack.AttackSnapshot;
import dev.rightknight.model.attack.AttackSnapshot.PieceState;

import java.util.*;

import static dev.rightknight.analysis.DirectRelationEvents.Status.*;
import static dev.rightknight.model.attack.AttackSnapshot.RelationKind.DEFENCE;

/** Bounded, legal lines from the real FEN, with its turn, castling rights and en passant square. */
final class PinTactics {
    private final Status status;
    private final Board board;
    private final Map<String, Move> moves = new HashMap<>();

    PinTactics(String fen, AttackSnapshot root) {
        board = new Board();
        if (fen == null || root == null) {
            status = MISSING_DATA;
            return;
        }
        status = load(fen, root.pieces());
    }

    private Status load(String fen, Map<String, PieceState> pieces) {
        try {
            var fields = fen.split(" ");
            if (fields.length < 4 || !Set.of("w", "b").contains(fields[1])) return INCOMPATIBLE_DATA;
            board.loadFromFen(fen);
            if (!matches(board, pieces) || Long.bitCount(board.getBitboard(Piece.WHITE_KING)) != 1
                    || Long.bitCount(board.getBitboard(Piece.BLACK_KING)) != 1) return INCOMPATIBLE_DATA;
            board.legalMoves().forEach(move -> moves.put(move.toString(), move));
            return AVAILABLE;
        } catch (RuntimeException malformedFen) {
            // chesslib can report malformed input via parser or move-generation exceptions.
            return INCOMPATIBLE_DATA;
        }
    }

    TacticalEvidence check(String uci, AttackSnapshot root, Position pins, Map<String, PieceState> after) {
        if (status != AVAILABLE) return TacticalEvidence.unavailable(status);
        var move = moves.get(uci);
        if (move == null) return TacticalEvidence.unavailable(INCOMPATIBLE_DATA);
        var branch = board.clone();
        if (!branch.doMove(move) || !matches(branch, after)) return TacticalEvidence.unavailable(INCOMPATIBLE_DATA);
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
                        .forEach(r -> captures.add(rearCapture(pin, uci, branch, r)));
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

    private RearCapture rearCapture(Pin pin, String departure, Board branch, Move capture) {
        var side = pin.pinner().state().color();
        int initial = balance(board, side);
        var captured = branch.clone();
        captured.doMove(capture);
        var line = new Line(List.of(departure, capture.toString()), balance(captured, side) - initial);
        List<Line> recaptures = new ArrayList<>();
        for (var recapture : captured.legalMoves()) {
            if (recapture.getTo() != capture.getTo()) continue;
            captured.doMove(recapture);
            recaptures.add(new Line(List.of(departure, capture.toString(), recapture.toString()),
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

    private static boolean matches(Board board, Map<String, PieceState> pieces) {
        if (Long.bitCount(board.getBitboard()) != pieces.size()) return false;
        return pieces.values().stream().allMatch(p -> board.getPiece(square(p.square())) == Piece.make(p.color(), p.type()));
    }

    private static Square square(String name) { return Square.valueOf(name.toUpperCase(Locale.ROOT)); }
}
