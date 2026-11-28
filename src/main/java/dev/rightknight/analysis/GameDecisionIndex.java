package dev.rightknight.analysis;

import dev.rightknight.analysis.ComplexityAssessment.UnknownReason;
import dev.rightknight.analysis.DecisionProfile.DiagnosticIssue;
import dev.rightknight.analysis.DecisionProfile.IssueCode;
import dev.rightknight.analysis.DirectRelationEvents.Status;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Set;

/** One row per imported pre-move position, for selecting which profiles to download. */
public record GameDecisionIndex(Metadata metadata, List<Position> positions) {
    public GameDecisionIndex { positions = List.copyOf(positions); }

    public record Metadata(String exportSchemaVersion, Instant exportedAt, String gameId, long gameAnalysisId,
            String engineName, Integer requestedDepth, Integer requestedMultiPv, ZonedDateTime runCompletedAt,
            String exporterGitRevision, String assessmentVersion, String eventRulesVersion, LossPolicy lossPolicy,
            int importedMoveCount, List<DiagnosticIssue> issues) {}

    public record Position(int ply, int moveNumber, String sideToMove, String fenBefore,
            Integer legalMoves, Boolean inCheck, Integer observed, Integer acceptable,
            Long bestSecondGapCp, Boolean candidateSetComplete, Status pinsStatus, Integer pinCount,
            Status lineAccessStatus, List<IssueCode> issues, Set<UnknownReason> unknownReasons,
            Set<UnknownReason> gapUnknownReasons) {}
}
