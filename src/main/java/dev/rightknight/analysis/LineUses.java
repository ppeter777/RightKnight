package dev.rightknight.analysis;

import com.github.bhlangonijr.chesslib.*;
import com.github.bhlangonijr.chesslib.move.Move;
import dev.rightknight.analysis.DirectRelationEvents.Participant;
import dev.rightknight.analysis.LineAccess.*;
import dev.rightknight.analysis.LineAccessCalculator.Line;
import dev.rightknight.model.attack.AttackSnapshot.PieceState;

import java.util.*;

import static com.github.bhlangonijr.chesslib.PieceType.*;
import static dev.rightknight.analysis.DirectRelationEvents.Status.*;
import static dev.rightknight.analysis.LegalPosition.square;

/** Legal occurrences on the affected lines, including the line actually stored for this root move. */
final class LineUses {
    static Uses calculate(LegalPosition.Branch branch, List<Line> lines, Map<String, Participant> before,
                          Map<String, Participant> after, String pv) {
        if (branch.status() != AVAILABLE) return Uses.unavailable(branch.status());
        var board = branch.after();
        var rootUse = uses(board, ids(before), lines);
        var afterIds = ids(after);
        var immediate = new ArrayList<MoveUse>();
        for (Move reply : board.legalMoves()) {
            board.doMove(reply);
            try {
                immediate.addAll(uses(board, afterIds, lines));
            } finally {
                board.undoMove();
            }
        }
        return new Uses(AVAILABLE, board.getSideToMove(), rootUse, List.copyOf(immediate),
                replay(branch, pv, afterIds, lines), true);
    }

    private static Map<Square, String> ids(Map<String, Participant> occupied) {
        var ids = new EnumMap<Square, String>(Square.class);
        occupied.forEach((s, p) -> ids.put(square(s), p.id()));
        return ids;
    }

    private record Visit(String pieceId, String line) {}

    private static Pv replay(LegalPosition.Branch branch, String pv, Map<Square, String> initialIds, List<Line> lines) {
        if (pv == null || pv.isBlank()) return Pv.unavailable(MISSING_DATA);
        var tokens = List.of(pv.trim().split("\\s+"));
        if (!tokens.getFirst().equals(branch.move().toString())) return Pv.unavailable(INCOMPATIBLE_DATA);
        var board = branch.after().clone();
        var ids = new EnumMap<>(initialIds);
        var seen = new HashSet<Visit>();
        var witnesses = new ArrayList<Witness>();
        for (int i = 1; i < tokens.size(); i++) {
            String token = tokens.get(i);
            var move = board.legalMoves().stream().filter(m -> token.equals(m.toString())).findFirst().orElse(null);
            if (move == null || !board.doMove(move)) return Pv.unavailable(INCOMPATIBLE_DATA);
            boolean firstReply = i == 1;
            for (var use : uses(board, ids, lines)) {
                // Keep the immediate PV reply and the first observed entry of each slider onto each affected line.
                var selected = use.access().stream().filter(a -> {
                    if (a.kind() == Kind.ENTRY && seen.add(new Visit(use.piece().id(), a.line()))) return true;
                    return firstReply;
                }).toList();
                if (!selected.isEmpty()) witnesses.add(new Witness(i, (i + 1) / 2,
                        new MoveUse(use.uci(), use.piece(), use.destination(), use.givesCheck(), use.entersSeventhRank(), selected)));
            }
            var backup = board.getBackup().getLast();
            if (backup.getCapturedPiece() != Piece.NONE) ids.remove(backup.getCapturedSquare());
            relocate(ids, move);
            if (backup.isCastleMove()) relocate(ids, backup.getRookCastleMove());
        }
        return new Pv(AVAILABLE, tokens, List.copyOf(witnesses));
    }

    private static void relocate(Map<Square, String> ids, Move move) {
        ids.put(move.getTo(), ids.remove(move.getFrom()));
    }

    /** board is immediately after the move; IDs still describe the preceding position. */
    private static List<MoveUse> uses(Board board, Map<Square, String> ids, List<Line> lines) {
        var backup = board.getBackup().getLast();
        var result = new ArrayList<MoveUse>(2);
        addUse(result, board, ids, lines, backup.getMove(), backup.getMovingPiece());
        if (backup.isCastleMove()) {
            var rook = backup.getRookCastleMove();
            addUse(result, board, ids, lines, rook, board.getPiece(rook.getTo()));
        }
        return List.copyOf(result);
    }

    private static void addUse(List<MoveUse> result, Board board, Map<Square, String> ids, List<Line> lines,
                               Move displacement, Piece departing) {
        var slider = board.getPiece(displacement.getTo());
        var type = slider.getPieceType();
        if (type != ROOK && type != BISHOP && type != QUEEN) return;
        String from = displacement.getFrom().name().toLowerCase(Locale.ROOT);
        String to = displacement.getTo().name().toLowerCase(Locale.ROOT);
        List<Access> access = new ArrayList<>();
        for (var line : lines) {
            int at = line.squares().indexOf(to);
            if (at < 0 || !line.supports(type)) continue;
            var kind = line.squares().contains(from) && line.supports(departing.getPieceType()) ? Kind.ALONG_LINE : Kind.ENTRY;
            access.add(new Access(line.key(), kind, reach(board, slider, line, at, -1), reach(board, slider, line, at, 1)));
        }
        if (access.isEmpty()) return;
        var actor = new Participant(ids.get(displacement.getFrom()), new PieceState(slider.getPieceSide(), departing.getPieceType(), from));
        char seventh = slider.getPieceSide() == Side.WHITE ? '7' : '2';
        boolean invades = type != BISHOP && to.charAt(1) == seventh && from.charAt(1) != seventh;
        result.add(new MoveUse(board.getBackup().getLast().getMove().toString(), actor, to, board.isKingAttacked(), invades, List.copyOf(access)));
    }

    private static Reach reach(Board board, Piece slider, Line line, int from, int step) {
        String last = null;
        for (int i = from + step; i >= 0 && i < line.squares().size(); i += step) {
            String targetSquare = line.squares().get(i);
            var target = board.getPiece(square(targetSquare));
            if (target != Piece.NONE) return new Reach(last,
                    new Contact(contact(board, slider, target, targetSquare, line), targetSquare));
            last = targetSquare;
        }
        return new Reach(last, null);
    }

    private static ContactKind contact(Board board, Piece slider, Piece target, String square, Line line) {
        if (target.getPieceSide() == slider.getPieceSide()) {
            if (target.getPieceType() == KING) return ContactKind.FRIENDLY_KING_BLOCKS;
            if (line.direction().equals("N") && slider.getPieceType() == ROOK && target.getPieceType() == ROOK)
                return ContactKind.DOUBLED_ROOKS;
            return ContactKind.DEFENCE;
        }
        if (target.getPieceType() == PAWN && board.getPieceLocation(target).stream()
                .noneMatch(s -> Math.abs(s.getFile().ordinal() - (square.charAt(0) - 'a')) == 1)) {
            return ContactKind.ISOLATED_PAWN_PRESSURE;
        }
        return ContactKind.ATTACK;
    }
}
