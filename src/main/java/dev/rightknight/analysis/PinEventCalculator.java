package dev.rightknight.analysis;

import com.github.bhlangonijr.chesslib.PieceType;
import dev.rightknight.analysis.DirectRelationEvents.Participant;
import dev.rightknight.analysis.DiscoveredAttackEvents.BatterySupport;
import dev.rightknight.analysis.PinEvents.*;
import dev.rightknight.model.attack.AttackDelta;
import dev.rightknight.model.attack.AttackSnapshot;
import dev.rightknight.model.attack.AttackSnapshot.PieceState;
import dev.rightknight.model.attack.AttackSnapshot.Relation;

import java.util.*;
import java.util.function.Predicate;
import java.util.function.Function;

import static com.github.bhlangonijr.chesslib.PieceType.*;
import static dev.rightknight.analysis.DirectRelationEvents.Status.*;
import static dev.rightknight.model.attack.AttackSnapshot.RelationKind.*;

public final class PinEventCalculator {
    private enum Ray {
        N(0, 1), NE(1, 1), E(1, 0), SE(1, -1), S(0, -1), SW(-1, -1), W(-1, 0), NW(-1, 1);
        final int dx, dy;
        Ray(int dx, int dy) { this.dx = dx; this.dy = dy; }

        boolean supports(PieceType type) {
            return type == QUEEN || type == (dx == 0 || dy == 0 ? ROOK : BISHOP);
        }

        Participant next(String from, Map<String, Participant> occupied) {
            int x = from.charAt(0) - 'a' + dx;
            int y = from.charAt(1) - '1' + dy;
            while (x >= 0 && x < 8 && y >= 0 && y < 8) {
                var occupant = occupied.get("" + (char) ('a' + x) + (char) ('1' + y));
                if (occupant != null) return occupant;
                x += dx;
                y += dy;
            }
            return null;
        }
    }

    public static Position before(AttackSnapshot root) {
        if (root == null) return Position.unavailable(MISSING_DATA);
        if (root.schemaVersion() < 1 || root.schemaVersion() > 3) return Position.unavailable(INCOMPATIBLE_DATA);
        return position(root, root.pieces(), root.relations());
    }

    private static Position position(AttackSnapshot root, Map<String, PieceState> pieces, Collection<Relation> edges) {
        var occupied = Participant.bySquare(pieces);
        if (occupied.size() != pieces.size()) return Position.unavailable(INCOMPATIBLE_DATA);
        List<Pin> pins = new ArrayList<>();
        for (var pinner : new TreeMap<>(occupied).values()) {
            for (var ray : Ray.values()) {
                if (!ray.supports(pinner.state().type())) continue;
                var blocker = ray.next(pinner.state().square(), occupied);
                if (blocker == null || blocker.state().color() == pinner.state().color()) continue;
                var rear = ray.next(blocker.state().square(), occupied);
                if (rear == null || rear.state().color() != blocker.state().color() || rear.state().type() == PAWN) continue;
                var kind = rear.state().type() == KING ? Kind.ABSOLUTE : Kind.RELATIVE_CANDIDATE;
                var attackers = root.calculatedKinds().contains(ATTACK) ? participants(edges, pieces,
                        r -> r.kind() == ATTACK && r.targetId().equals(blocker.id()), Relation::sourceId) : null;
                boolean hasDefence = root.calculatedKinds().contains(DEFENCE);
                var rearDefenders = hasDefence && kind == Kind.RELATIVE_CANDIDATE ? participants(edges, pieces,
                        r -> r.kind() == DEFENCE && r.targetId().equals(rear.id()), Relation::sourceId) : null;
                var defended = hasDefence ? participants(edges, pieces,
                        r -> r.kind() == DEFENCE && r.sourceId().equals(blocker.id()), Relation::targetId) : null;
                pins.add(new Pin(kind, pinner, blocker, rear, ray.name(), new Material(value(pinner), value(blocker),
                        value(rear)), attackers, rearDefenders, defended, Significance.UNKNOWN));
            }
        }
        return new Position(AVAILABLE, pins);
    }

    private static List<Participant> participants(Collection<Relation> edges, Map<String, PieceState> pieces,
                                                  Predicate<Relation> matches, Function<Relation, String> endpoint) {
        return DirectRelationEventCalculator.participants(edges.stream().filter(matches).map(endpoint).toList(), pieces);
    }

    private static Integer value(Participant p) {
        return p.state().type() == KING ? null : ValuableAttackEvents.value(p.state().type());
    }

    static PinEvents changes(AttackSnapshot root, Position before, LegalPosition.Branch legal, AttackDelta delta,
                             Map<String, PieceState> pieces, BatteryEventCalculator.Positions batteries) {
        if (before.status() != AVAILABLE) return PinEvents.unavailable(before.status());
        for (var change : delta.pieceChanges()) {
            if (!Objects.equals(change.before(), root.pieces().get(change.pieceId()))) {
                return PinEvents.unavailable(INCOMPATIBLE_DATA);
            }
        }
        var edges = new HashSet<>(root.relations());
        edges.removeAll(delta.removedRelations());
        edges.addAll(delta.addedRelations());
        var after = position(root, pieces, edges);
        if (after.status() != AVAILABLE) return PinEvents.unavailable(after.status());
        var remaining = new LinkedHashMap<Id, Pin>();
        after.pins().forEach(pin -> remaining.put(pin.id(), pin));
        List<Change> changes = new ArrayList<>();
        for (var old : before.pins()) {
            var current = remaining.remove(old.id());
            if (current == null) {
                changes.add(new Change(Transition.REMOVED, old, null, removal(old, pieces), null, null, null));
                continue;
            }
            var side = old.pinner().state().color();
            var support = batteries == null ? null : new BatterySupport(
                    batteries.beforeRays(old.blocker().state().square(), side, root.pieces()),
                    batteries.afterRays(current.blocker().state().square(), side, pieces));
            if (old.equals(current) && (support == null || support.before().equals(support.after()))) continue;
            Boolean moreDirect = old.directAttackersOfBlocker() == null ? null :
                    current.directAttackersOfBlocker().size() > old.directAttackersOfBlocker().size();
            Boolean moreSupport = support == null ? null : support.afterSupportCount() > support.beforeSupportCount();
            changes.add(new Change(Transition.PERSISTED, old, current, null, moreDirect, moreSupport, support));
        }
        remaining.values().forEach(pin -> changes.add(new Change(Transition.CREATED, null, pin, null, null, null, null)));
        return new PinEvents(AVAILABLE, root.calculatedKinds().contains(ATTACK) ? AVAILABLE : MISSING_DATA,
                batteries == null ? MISSING_DATA : AVAILABLE, changes, PinTactics.check(legal, root, before, pieces));
    }

    private static Removal removal(Pin old, Map<String, PieceState> pieces) {
        var pinner = pieces.get(old.pinner().id());
        var blocker = pieces.get(old.blocker().id());
        var rear = pieces.get(old.rear().id());
        if (blocker == null) return Removal.BLOCKER_CAPTURED;
        if (pinner == null) return Removal.PINNER_CAPTURED;
        if (rear == null) return Removal.REAR_CAPTURED;
        if (!old.blocker().state().equals(blocker)) return Removal.BLOCKER_MOVED;
        if (!old.pinner().state().equals(pinner)) return Removal.PINNER_MOVED;
        if (!old.rear().state().equals(rear)) return Removal.REAR_MOVED;
        return Removal.LINE_INTERRUPTED;
    }
}
