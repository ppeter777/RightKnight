package dev.rightknight.analysis;

import com.github.bhlangonijr.chesslib.Side;
import dev.rightknight.analysis.DirectRelationEvents.Participant;
import dev.rightknight.analysis.DirectRelationEvents.Status;

import java.util.List;
import java.util.Map;

/** A branch overlays the root layouts by the same endpoint pair, e.g. c8-h3. */
public record LineAccess(Status status, Status geometricEntryStatus, List<FileChange> fileChanges, List<SquareChange> squares,
                         Map<String, ChangedLine> lines, Uses uses) {
    static LineAccess unavailable(Status status) {
        return new LineAccess(status, status, List.of(), List.of(), Map.of(), Uses.unavailable(status));
    }

    public record Position(Status status, Status geometricEntryStatus, Map<String, FileState> files, Map<String, Layout> lines) {
        public static Position unavailable(Status status) { return new Position(status, status, Map.of(), Map.of()); }
    }
    public enum FileState { OPEN, HALF_OPEN_FOR_WHITE, HALF_OPEN_FOR_BLACK, PAWNS_OF_BOTH_COLORS }
    public record FileChange(String file, FileState before, FileState after) {}
    public record SquareChange(String square, Participant before, Participant after) {}

    /** Obstacles and empty segments follow direction. A null stop denotes the board edge. */
    public record Layout(String direction, List<Participant> obstacles, List<Segment> emptySegments,
                         List<String> onLineIds, List<Entry> geometricEntries) {}
    public record Segment(String first, String last, String backwardStopId, String forwardStopId) {}
    /** Indices address discoveredAttacks.added and batteries.changes of this branch; null means unavailable. */
    public record ChangedLine(Layout after, List<Integer> discoveredAttackIndices,
                              List<Integer> batteryChangeIndices) {}
    public record Entry(Participant piece, List<String> squares) {}

    public record Uses(Status status, Side nextToMove, List<MoveUse> rootMove, List<MoveUse> immediate,
                       Pv savedPv, boolean tacticalValueRequiresReplyAssessment) {
        static Uses unavailable(Status status) {
            return new Uses(status, null, List.of(), List.of(), Pv.unavailable(status), true);
        }
    }
    public enum Kind { ENTRY, ALONG_LINE }
    public enum ContactKind { ATTACK, ISOLATED_PAWN_PRESSURE, DEFENCE, DOUBLED_ROOKS, FRIENDLY_KING_BLOCKS }
    public record Contact(ContactKind kind, String targetSquare) {}
    public record Reach(String lastEmptySquare, Contact stop) {}
    public record Access(String line, Kind kind, Reach backward, Reach forward) {}
    /** piece is the slider at departure. Castling may realize access with the accompanying rook. */
    public record MoveUse(String uci, Participant piece, String destination, boolean givesCheck,
                          boolean entersSeventhRank, List<Access> access) {}
    public record Pv(Status status, List<String> uci, List<Witness> witnesses) {
        static Pv unavailable(Status status) { return new Pv(status, List.of(), List.of()); }
    }
    /** afterPly and sideMoves start at one AFTER the root move. uci[afterPly] is the witness move. */
    public record Witness(int afterPly, int sideMoves, MoveUse move) {}
}
