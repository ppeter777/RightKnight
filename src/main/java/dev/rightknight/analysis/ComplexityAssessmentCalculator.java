package dev.rightknight.analysis;

import com.github.bhlangonijr.chesslib.Piece;
import com.github.bhlangonijr.chesslib.move.Move;
import dev.rightknight.model.GameMoveAnalysisCandidateEntity;
import dev.rightknight.model.GameMoveAnalysisEntity;
import org.springframework.stereotype.Component;
import java.util.*;
import static dev.rightknight.analysis.ComplexityAssessment.*;

/** Reads only supplied data. No engine calls, DB access, played-move quality or solve-time input. */
@Component
public class ComplexityAssessmentCalculator {
    public static final String MODEL_VERSION = "complexity-diagnostic-v5";
    private final PositionComplexityCalculator positions;
    private final MoveFeatureClassifier moves;

    public ComplexityAssessmentCalculator(PositionComplexityCalculator positions, MoveFeatureClassifier moves) {
        this.positions = positions;
        this.moves = moves;
    }

    public ComplexityAssessment calculate(GameMoveAnalysisEntity analysis,
            List<GameMoveAnalysisCandidateEntity> candidates, String fenBefore,
            Integer requestedMultiPv, int topPvLimit) {
        return calculate(analysis, candidates, fenBefore, requestedMultiPv, topPvLimit, LossPolicy.v2());
    }

    public ComplexityAssessment calculate(GameMoveAnalysisEntity analysis,
            List<GameMoveAnalysisCandidateEntity> candidates, String fenBefore,
            Integer requestedMultiPv, int topPvLimit, LossPolicy policy) {
        return calculate(analysis, candidates, fenBefore, requestedMultiPv, topPvLimit, policy, 100);
    }

    public ComplexityAssessment calculate(GameMoveAnalysisEntity analysis,
            List<GameMoveAnalysisCandidateEntity> candidates, String fenBefore,
            Integer requestedMultiPv, int topPvLimit, LossPolicy policy, int advantageThresholdCp) {
        Objects.requireNonNull(analysis, "analysis");
        Objects.requireNonNull(policy, "policy");
        if (topPvLimit <= 0) {
            throw new IllegalArgumentException("MultiPV limits must be positive");
        }
        for (var candidate : candidates) {
            var parent = candidate.getGameMoveAnalysis();
            if (parent != null && parent != analysis && (analysis.getId() == null
                    || !analysis.getId().equals(parent.getId()))) {
                throw new IllegalArgumentException("Candidate belongs to a different root analysis");
            }
        }
        var scores = CandidateScores.compare(analysis.getLegalMovesCount(), candidates, fenBefore, requestedMultiPv, policy);
        List<CandidateAssessment> results = new ArrayList<>();
        for (var comparison : scores.ranked()) {
            var candidate = comparison.candidate();
            var loss = comparison.loss();
            Piece pieceAfter = null;
            if (scores.legal() != null) {
                Move move = scores.legal().get(candidate.getMoveUci());
                pieceAfter = move.getPromotion() == Piece.NONE ? scores.board().getPiece(move.getFrom()) : move.getPromotion();
            }
            results.add(new CandidateAssessment(candidate.getPvRank(), candidate.getMoveUci(),
                    candidate.getEvalCp(), candidate.getMateIn(), candidate.getDepth(), candidate.getScoreBound(),
                    loss, policy.classify(loss), policy.acceptable(loss), comparison.reasons(),
                    moves.classify(candidate, analysis.getPreviousMoveCapture(), pieceAfter, analysis.getAttackSnapshotBefore())));
        }
        Integer acceptable = scores.acceptable();
        var inWindow = results.stream().filter(c -> c.pvRank() <= topPvLimit).toList();
        int expectedRanks = scores.legal() == null ? topPvLimit : Math.min(topPvLimit, scores.legal().size());
        boolean windowComplete = inWindow.size() == expectedRanks;
        // Distinct positive ranks <= expectedRanks must cover the full prefix.
        windowComplete &= inWindow.stream().allMatch(c -> c.pvRank() <= expectedRanks);
        var lossRanks = new EnumMap<LossCategory, List<Integer>>(LossCategory.class);
        for (var category : LossCategory.values()) {
            lossRanks.put(category, inWindow.stream().filter(c -> c.lossCategory() == category).map(CandidateAssessment::pvRank).toList());
        }
        var featureRanks = new EnumMap<CandidateMoveCategory, CategoryEvidence>(CandidateMoveCategory.class);
        for (var category : CandidateMoveCategory.values()) {
            var present = inWindow.stream().filter(c -> c.features().categories().contains(category)).toList();
            featureRanks.put(category, new CategoryEvidence(present.stream().map(CandidateAssessment::pvRank).toList(),
                    inWindow.stream().filter(c -> c.features().unknownCategories().contains(category)).map(CandidateAssessment::pvRank).toList(),
                    present.stream().filter(c -> Boolean.TRUE.equals(c.acceptable())).map(CandidateAssessment::pvRank).toList()));
        }
        return new ComplexityAssessment(MODEL_VERSION, policy, requestedMultiPv, results.size(),
                scores.complete(), positions.calculate(analysis), scores.gap(), scores.gapReasons(),
                acceptable, acceptable == null ? null : acceptable / (double) results.size(), scores.unknownReasons(), results,
                new RankWindow(topPvLimit, windowComplete, inWindow.size(), acceptableCount(inWindow), lossRanks, featureRanks),
                ComplexityExplanations.calculate(analysis, results, scores.complete(), advantageThresholdCp), 1.0);
    }

    private static Integer acceptableCount(List<CandidateAssessment> candidates) {
        if (candidates.isEmpty() || candidates.stream().anyMatch(c -> c.acceptable() == null)) return null;
        return (int) candidates.stream().filter(c -> Boolean.TRUE.equals(c.acceptable())).count();
    }
}
