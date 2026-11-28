package dev.rightknight.analysis;

import com.github.bhlangonijr.chesslib.PieceType;
import com.github.bhlangonijr.chesslib.Side;
import dev.rightknight.analysis.DirectRelationEvents.Participant;
import dev.rightknight.analysis.DirectRelationEvents.Status;
import dev.rightknight.analysis.LineAccess.*;
import dev.rightknight.model.attack.AttackDelta;
import dev.rightknight.model.attack.AttackSnapshot;
import dev.rightknight.model.attack.AttackSnapshot.PieceState;

import java.util.*;
import java.util.function.Predicate;

import static com.github.bhlangonijr.chesslib.PieceType.*;
import static dev.rightknight.analysis.DirectRelationEvents.Status.*;
import static dev.rightknight.analysis.LineAccess.FileState.*;

public final class LineAccessCalculator {
    record Line(String key, String direction, String reverseDirection, List<String> squares) {
        boolean supports(PieceType type) {
            return type == QUEEN || type == (direction.length() == 1 ? ROOK : BISHOP);
        }
    }

    // Lines have one canonical order, from the lower file (or lower rank for files).
    private static final List<Line> LINES = lines();
    private final AttackSnapshot root;
    private final Map<String, Participant> before;
    private final Map<String, Set<String>> rootControls;
    final Position position;

    LineAccessCalculator(AttackSnapshot root) {
        this.root = root;
        before = root == null ? Map.of() : Participant.bySquare(root.pieces());
        rootControls = controlsBefore(root);
        var status = rootStatus(root);
        if (status != AVAILABLE) {
            position = Position.unavailable(status);
        } else {
            var layouts = new LinkedHashMap<String, Layout>();
            for (var line : LINES) {
                var entries = entries(line, rootControls, root.pieces(), before);
                layouts.put(line.key(), layout(line, before, entries));
            }
            position = new Position(AVAILABLE, rootControls == null ? MISSING_DATA : AVAILABLE, files(before.values()), Collections.unmodifiableMap(layouts));
        }
    }

    public static Status rootStatus(AttackSnapshot root) {
        if (root == null) return MISSING_DATA;
        if (root.schemaVersion() < 1 || root.schemaVersion() > 3 ||
                root.pieces().entrySet().stream().anyMatch(e -> !e.getKey().equals(e.getValue().square()))) {
            return INCOMPATIBLE_DATA;
        }
        return AVAILABLE;
    }

    LineAccess changes(AttackDelta delta, Map<String, PieceState> pieces, DiscoveredAttackEvents discovered,
                       BatteryEvents batteries, LegalPosition.Branch branch, String pv) {
        if (position.status() != AVAILABLE) return LineAccess.unavailable(position.status());
        var after = Participant.bySquare(pieces);
        var changedIds = new HashSet<String>();
        for (var c : delta.pieceChanges()) {
            if (!changedIds.add(c.pieceId()) || !Objects.equals(root.pieces().get(c.pieceId()), c.before())
                    || c.before() == null) return LineAccess.unavailable(INCOMPATIBLE_DATA);
        }
        if (after.size() != pieces.size()) return LineAccess.unavailable(INCOMPATIBLE_DATA);

        var fileChanges = new ArrayList<FileChange>();
        files(after.values()).forEach((file, state) -> {
            var old = position.files().get(file);
            if (old != state) fileChanges.add(new FileChange(file, old, state));
        });
        var changedSquares = new TreeSet<String>();
        for (var c : delta.pieceChanges()) {
            changedSquares.add(c.before().square());
            if (c.after() != null) changedSquares.add(c.after().square());
        }
        var squares = changedSquares.stream().filter(s -> !Objects.equals(before.get(s), after.get(s)))
                .map(s -> new SquareChange(s, before.get(s), after.get(s))).toList();
        var affected = new ArrayList<Line>();
        var controls = controlsAfter(delta);
        var lines = new LinkedHashMap<String, ChangedLine>();
        for (var line : LINES) {
            var entries = entries(line, controls, pieces, after);
            boolean sameOccupancy = Collections.disjoint(line.squares(), changedSquares);
            if (sameOccupancy && entries.equals(position.lines().get(line.key()).geometricEntries())) continue;
            affected.add(line);
            var attackRefs = indices(discovered.status(), discovered.added(), a ->
                    line.squares().contains(a.attacker().state().square()) && line.squares().contains(a.target().state().square()));
            var batteryRefs = indices(batteries.status(), batteries.changes(), b ->
                    line.squares().contains(b.square()) && (line.direction().equals(b.direction())
                            || line.reverseDirection().equals(b.direction())));
            lines.put(line.key(), new ChangedLine(layout(line, after, entries), attackRefs, batteryRefs));
        }
        return new LineAccess(AVAILABLE, controls == null ? MISSING_DATA : AVAILABLE, List.copyOf(fileChanges),
                squares, Collections.unmodifiableMap(lines), LineUses.calculate(branch, affected, before, after, pv));
    }

    private static <T> List<Integer> indices(Status status, List<T> events, Predicate<T> onLine) {
        if (status != AVAILABLE) return null;
        var indices = new ArrayList<Integer>();
        for (int i = 0; i < events.size(); i++) {
            if (onLine.test(events.get(i))) indices.add(i);
        }
        return List.copyOf(indices);
    }

    private static Map<String, FileState> files(Collection<Participant> pieces) {
        var result = new LinkedHashMap<String, FileState>();
        for (char file = 'a'; file <= 'h'; file++) {
            var colors = EnumSet.noneOf(Side.class);
            for (var p : pieces) {
                if (p.state().type() == PAWN && p.state().square().charAt(0) == file) colors.add(p.state().color());
            }
            var state = switch (colors.size()) {
                case 0 -> OPEN;
                case 1 -> colors.contains(Side.WHITE) ? HALF_OPEN_FOR_BLACK : HALF_OPEN_FOR_WHITE;
                default -> PAWNS_OF_BOTH_COLORS;
            };
            result.put(String.valueOf(file), state);
        }
        return Collections.unmodifiableMap(result);
    }

    private static Layout layout(Line line, Map<String, Participant> occupied, List<Entry> entries) {
        var stops = new ArrayList<Participant>();
        var users = new ArrayList<String>();
        var segments = new ArrayList<Segment>();
        String first = null, last = null, back = null;
        for (String square : line.squares()) {
            var stop = occupied.get(square);
            if (stop == null) {
                if (first == null) first = square;
                last = square;
            } else {
                if (first != null) segments.add(new Segment(first, last, back, stop.id()));
                first = null;
                back = stop.id();
                stops.add(stop);
                if (line.supports(stop.state().type())) users.add(stop.id());
            }
        }
        if (first != null) segments.add(new Segment(first, last, back, null));
        return new Layout(line.direction(), List.copyOf(stops), List.copyOf(segments), List.copyOf(users), entries);
    }

    private static Map<String, Set<String>> controlsBefore(AttackSnapshot root) {
        if (root == null || root.squareControl() == null) return null;
        var result = new HashMap<String, Set<String>>();
        root.squareControl().forEach((square, sides) -> {
            var ids = new HashSet<String>();
            sides.values().forEach(ids::addAll);
            result.put(square, ids);
        });
        return result;
    }

    private Map<String, Set<String>> controlsAfter(AttackDelta delta) {
        if (rootControls == null || delta.addedControls() == null || delta.removedControls() == null) return null;
        var result = new HashMap<String, Set<String>>();
        rootControls.forEach((square, ids) -> result.put(square, new HashSet<>(ids)));
        for (var c : delta.removedControls()) result.get(c.square()).remove(c.sourceId());
        for (var c : delta.addedControls()) result.get(c.square()).add(c.sourceId());
        return result;
    }

    private static List<Entry> entries(Line line, Map<String, Set<String>> controls, Map<String, PieceState> pieces,
                                       Map<String, Participant> occupied) {
        if (controls == null) return List.of();
        var byId = new TreeMap<String, List<String>>();
        for (String square : line.squares()) {
            var target = occupied.get(square);
            for (String id : controls.get(square)) {
                var p = pieces.get(id);
                if (p == null || !line.supports(p.type()) || line.squares().contains(p.square())) continue;
                if (target != null && (target.state().color() == p.color() || target.state().type() == KING)) continue;
                byId.computeIfAbsent(id, ignored -> new ArrayList<>()).add(square);
            }
        }
        return byId.entrySet().stream().map(e -> new Entry(new Participant(e.getKey(), pieces.get(e.getKey())),
                List.copyOf(e.getValue()))).toList();
    }

    private static List<Line> lines() {
        var result = new ArrayList<Line>();
        for (int i = 0; i < 8; i++) {
            add(result, i, 0, 0, 1, "N", "S");
            add(result, 0, i, 1, 0, "E", "W");
            add(result, 0, i, 1, 1, "NE", "SW");
            add(result, 0, i, 1, -1, "SE", "NW");
            if (i > 0) {
                add(result, i, 0, 1, 1, "NE", "SW");
                add(result, i, 7, 1, -1, "SE", "NW");
            }
        }
        return List.copyOf(result);
    }

    private static void add(List<Line> lines, int file, int rank, int dx, int dy, String direction, String reverseDirection) {
        var squares = new ArrayList<String>();
        while (file < 8 && rank >= 0 && rank < 8) {
            squares.add("" + (char) ('a' + file) + (char) ('1' + rank));
            file += dx;
            rank += dy;
        }
        if (squares.size() >= 2) lines.add(new Line(squares.getFirst() + "-" + squares.getLast(),
                direction, reverseDirection, List.copyOf(squares)));
    }
}
