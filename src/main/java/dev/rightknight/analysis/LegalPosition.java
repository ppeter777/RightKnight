package dev.rightknight.analysis;

import com.github.bhlangonijr.chesslib.*;
import com.github.bhlangonijr.chesslib.move.Move;
import dev.rightknight.analysis.DirectRelationEvents.Status;
import dev.rightknight.model.attack.AttackSnapshot;
import dev.rightknight.model.attack.AttackSnapshot.PieceState;

import java.util.*;

import static dev.rightknight.analysis.DirectRelationEvents.Status.*;

/** Validate the real turn and board once for all diagnostic branches of a root. */
final class LegalPosition {
    record Branch(Status status, Board before, Move move, Board after) {}
    private final Board board = new Board();
    private final Map<String, Move> moves = new HashMap<>();
    private final Status status;

    LegalPosition(String fen, AttackSnapshot root) {
        status = fen == null || root == null ? MISSING_DATA : load(fen, root.pieces());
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
            return INCOMPATIBLE_DATA;
        }
    }

    Branch branch(String uci, Map<String, PieceState> after) {
        if (status != AVAILABLE) return new Branch(status, null, null, null);
        var move = moves.get(uci);
        var copy = board.clone();
        if (move == null || !copy.doMove(move) || !matches(copy, after)) {
            return new Branch(INCOMPATIBLE_DATA, null, null, null);
        }
        return new Branch(AVAILABLE, board, move, copy);
    }

    private static boolean matches(Board board, Map<String, PieceState> pieces) {
        if (Long.bitCount(board.getBitboard()) != pieces.size()) return false;
        return pieces.values().stream().allMatch(p -> board.getPiece(square(p.square())) == Piece.make(p.color(), p.type()));
    }

    static Square square(String name) { return Square.valueOf(name.toUpperCase(Locale.ROOT)); }
}
