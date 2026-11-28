package dev.rightknight.analysis;

import dev.rightknight.analysis.DirectRelationEvents.Participant;
import dev.rightknight.analysis.DirectRelationEvents.Status;
import dev.rightknight.analysis.DiscoveredAttackEvents.BatterySupport;

import java.util.List;

/** Geometry has an independent availability boundary from legal continuations. */
public record PinEvents(Status status, Status directPressureStatus, Status batterySupportStatus,
                        List<Change> changes, TacticalEvidence tactics) {
    public PinEvents { changes = List.copyOf(changes); }

    static PinEvents unavailable(Status status) {
        return new PinEvents(status, status, status, List.of(), TacticalEvidence.unavailable(status));
    }

    public record Position(Status status, List<Pin> pins) {
        public Position { pins = List.copyOf(pins); }
        public static Position unavailable(Status status) { return new Position(status, List.of()); }
    }

    public enum Kind { ABSOLUTE, RELATIVE_CANDIDATE }
    public enum Significance { UNKNOWN }
    public record Id(String pinner, String blocker, String rear) {}
    public record Material(Integer pinner, Integer blocker, Integer rear) {}

    public record Pin(Kind kind, Participant pinner, Participant blocker, Participant rear, String direction,
                      Material material, List<Participant> directAttackersOfBlocker, List<Participant> rearDefenders,
                      List<Participant> defendedByBlocker, Significance tacticalSignificance) {
        Id id() { return new Id(pinner.id(), blocker.id(), rear.id()); }
    }

    public enum Transition { CREATED, REMOVED, PERSISTED }
    public enum Removal { PINNER_CAPTURED, BLOCKER_CAPTURED, REAR_CAPTURED, PINNER_MOVED, BLOCKER_MOVED,
                          REAR_MOVED, LINE_INTERRUPTED }

    /** PERSISTED is emitted for a change of state or evidence of the same three identities. */
    public record Change(Transition transition, Pin before, Pin after, Removal removal,
                         Boolean directPressureIncreased, Boolean batterySupportIncreased, BatterySupport batteries) {}

    /** null defenceReplies means the root did not record geometric DEFENCE. */
    public record TacticalEvidence(Status status, List<DefenceReply> defenceReplies, List<RearCapture> rearCaptures) {
        static TacticalEvidence unavailable(Status status) { return new TacticalEvidence(status, null, null); }
    }

    public record DefenceReply(Id pin, Participant captured, String captureUci, String from, String to,
                               List<String> legalRecaptures) {}

    /** Nominal material balance change since the root, measured for the pinner's side, along these exact plies. */
    public record Line(List<String> uci, int materialDelta) {
        public Line { uci = List.copyOf(uci); }
    }
    public record RearCapture(Id pin, Line capture, List<Line> immediateRecaptures) {}
}
