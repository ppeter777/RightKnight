package dev.rightknight.analysis;

import dev.rightknight.analysis.DirectRelationEvents.*;
import dev.rightknight.model.attack.AttackDelta;
import dev.rightknight.model.attack.AttackSnapshot;
import dev.rightknight.model.attack.AttackSnapshot.PieceState;
import dev.rightknight.model.attack.AttackSnapshot.Relation;
import dev.rightknight.model.attack.AttackSnapshot.RelationKind;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Pattern;

import static dev.rightknight.model.attack.AttackSnapshot.RelationKind.ATTACK;
import static dev.rightknight.model.attack.AttackSnapshot.RelationKind.DEFENCE;

public final class DirectRelationEventCalculator {
    public static final String MODEL_VERSION = "direct-relation-events-v3";
    private static final Pattern UCI = Pattern.compile("[a-h][1-8][a-h][1-8][qrbn]?");

    private record Incoming(String targetId, RelationKind kind) {}

    static Status inputStatus(String moveUci, AttackSnapshot root, AttackDelta delta) {
        if (root == null || delta == null) return Status.MISSING_DATA;
        if (root.schemaVersion() < 1 || root.schemaVersion() > 3
                || delta.schemaVersion() != root.schemaVersion() || moveUci == null
                || !moveUci.equals(delta.moveUci()) || !UCI.matcher(moveUci).matches()) {
            return Status.INCOMPATIBLE_DATA;
        }
        return Status.AVAILABLE;
    }

    public DirectRelationEvents calculate(String moveUci, AttackSnapshot root, AttackDelta delta) {
        return at(root, null).calculate(moveUci, delta);
    }

    public static Position at(AttackSnapshot root, String fenBefore) {
        return new Position(root, fenBefore);
    }

    /** Shared by played and every candidate. Each branch still starts at the same root. */
    public static final class Position {
        private final AttackSnapshot root;
        private final PinEvents.Position pins;
        private final LegalPosition legal;
        private final LineAccessCalculator lines;

        private Position(AttackSnapshot root, String fenBefore) {
            this.root = root;
            pins = PinEventCalculator.before(root);
            legal = new LegalPosition(fenBefore, root);
            lines = new LineAccessCalculator(root);
        }

        public LineAccess.Position lines() { return lines.position; }

        public PinEvents.Position pins() { return pins; }

        public DirectRelationEvents calculate(String moveUci, AttackDelta delta) {
            return calculate(moveUci, delta, null);
        }

        public DirectRelationEvents calculate(String moveUci, AttackDelta delta, String pv) {
            return events(moveUci, root, delta, pins, legal, lines, pv);
        }
    }

    private static DirectRelationEvents events(String moveUci, AttackSnapshot root, AttackDelta delta,
                                              PinEvents.Position pins, LegalPosition legal,
                                              LineAccessCalculator lines, String pv) {
        var status = inputStatus(moveUci, root, delta);
        if (status != Status.AVAILABLE) {
            return new DirectRelationEvents(moveUci, status, List.of(), List.of());
        }

        var after = delta.piecesAfter(root);
        var branch = legal.branch(moveUci, after);
        var batteries = BatteryEventCalculator.positions(root, delta, after);
        var directTargets = new TreeSet<String>();
        for (var piece : delta.pieceChanges()) {
            if (piece.after() == null) directTargets.add(piece.pieceId());
        }

        var before = incoming(root.relations());
        var removed = incoming(delta.removedRelations());
        var added = incoming(delta.addedRelations());
        removed.keySet().forEach(key -> directTargets.add(key.targetId()));
        added.keySet().forEach(key -> directTargets.add(key.targetId()));

        var targets = new TreeSet<>(directTargets);
        // A piece can move and remain under attack with exactly the same incoming edges.
        for (var piece : delta.pieceChanges()) {
            if (piece.after() != null) targets.add(piece.pieceId());
        }
        boolean threatsAvailable = root.calculatedKinds().containsAll(List.of(ATTACK, DEFENCE));
        List<UndefendedPieceEvents.Change> threats = new ArrayList<>();
        List<MovedIntoAttackEvents.Change> landings = new ArrayList<>();
        List<DiscoveredAttackEvents.Attack> discoveries = new ArrayList<>();
        String from = moveUci.substring(0, 2);
        var mover = new Participant(from, root.pieces().get(from));
        List<TargetChange> changes = new ArrayList<>();
        for (String id : targets) {
            Map<RelationKind, SourcesChange> byKind = new EnumMap<>(RelationKind.class);
            boolean captured = !after.containsKey(id);
            for (RelationKind kind : root.calculatedKinds()) {
                var key = new Incoming(id, kind);
                int oldCount = before.getOrDefault(key, List.of()).size();
                var lost = participants(removed.getOrDefault(key, List.of()), root.pieces());
                var gained = participants(added.getOrDefault(key, List.of()), after);
                byKind.put(kind, SourcesChange.compare(oldCount, lost, gained, captured));
            }
            var target = new TargetChange(id, root.pieces().get(id), after.get(id), byKind.get(ATTACK), byKind.get(DEFENCE));
            if (directTargets.contains(id)) changes.add(target);
            var attackers = before.getOrDefault(new Incoming(id, ATTACK), List.of());
            var defenders = before.getOrDefault(new Incoming(id, DEFENCE), List.of());
            discoveries.addAll(DiscoveredAttackEvents.opened(target, mover, attackers, defenders, root.pieces(), after, batteries));
            if (threatsAvailable) {
                UndefendedPieceEvents.change(target, attackers, root.pieces(), after, moveUci)
                        .ifPresent(threats::add);
                MovedIntoAttackEvents.change(target, attackers, defenders, after).ifPresent(landings::add);
            }
        }
        var discoveryStatus = root.calculatedKinds().contains(ATTACK) ? Status.AVAILABLE : Status.MISSING_DATA;
        var threatStatus = threatsAvailable ? Status.AVAILABLE : Status.MISSING_DATA;
        var direct = DirectAttackIndex.from(root, delta);
        var discovered = new DiscoveredAttackEvents(discoveryStatus, discoveries);
        var batteryEvents = BatteryEventCalculator.calculate(root, delta, after, batteries);
        return new DirectRelationEvents(moveUci, Status.AVAILABLE, root.calculatedKinds(), changes,
                batteryEvents, SquareControlEventCalculator.calculate(root, delta, after),
                new UndefendedPieceEvents(threatStatus, threats),
                ValuableAttackEvents.calculate(root, delta, after), new MovedIntoAttackEvents(threatStatus, landings),
                discovered, ForkEvents.calculate(root, direct, after, batteries),
                CombinedAttackEvents.calculate(from, after, direct, discovered),
                PinEventCalculator.changes(root, pins, branch, delta, after, batteries),
                lines.changes(delta, after, discovered, batteryEvents, branch, pv));
    }

    private static Map<Incoming, List<String>> incoming(List<Relation> relations) {
        Map<Incoming, List<String>> result = new HashMap<>();
        for (Relation relation : relations) {
            var key = new Incoming(relation.targetId(), relation.kind());
            result.computeIfAbsent(key, ignored -> new ArrayList<>()).add(relation.sourceId());
        }
        return result;
    }

    static List<Participant> participants(List<String> ids, Map<String, PieceState> pieces) {
        return ids.stream().sorted().map(id -> new Participant(id, pieces.get(id))).toList();
    }
}
