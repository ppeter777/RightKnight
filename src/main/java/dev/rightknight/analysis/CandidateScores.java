package dev.rightknight.analysis;

import com.github.bhlangonijr.chesslib.Board;
import com.github.bhlangonijr.chesslib.move.Move;
import dev.rightknight.engine.ScoreBound;
import java.util.*;
import dev.rightknight.analysis.ComplexityAssessment.UnknownReason;
import static dev.rightknight.analysis.ComplexityAssessment.UnknownReason.*;

/** Score comparison shared by the full assessment and the position index. */
public record CandidateScores<T extends CandidateScores.Input>(Board board, Map<String, Move> legal, List<Ranked<T>> ranked,
        Long gap, Set<UnknownReason> gapReasons, Integer acceptable, Boolean complete,
        Set<UnknownReason> unknownReasons) {
    public interface Input {
        Integer getPvRank();
        String getMoveUci();
        Integer getDepth();
        Integer getEvalCp();
        Integer getMateIn();
        ScoreBound getScoreBound();
    }

    public record Ranked<T>(T candidate, Long loss, Set<UnknownReason> reasons) {}

    public static <T extends Input> CandidateScores<T> compare(Integer storedLegalCount, List<T> candidates,
            String fenBefore, Integer requestedMultiPv, LossPolicy policy) {
        if (requestedMultiPv != null && requestedMultiPv <= 0) {
            throw new IllegalArgumentException("MultiPV limits must be positive");
        }
        Board board = null;
        Map<String, Move> legal = null;
        if (fenBefore != null) {
            board = new Board();
            board.loadFromFen(fenBefore);
            legal = new HashMap<>();
            for (Move move : board.legalMoves()) legal.put(move.toString(), move);
            if (storedLegalCount != null && storedLegalCount != legal.size()) {
                throw new IllegalArgumentException("Legal move count does not match root FEN: stored="
                        + storedLegalCount + ", legal=" + legal.size());
            }
        }
        Set<Integer> ranks = new HashSet<>();
        Set<String> ucis = new HashSet<>();
        for (var candidate : candidates) {
            if (candidate.getPvRank() == null || candidate.getPvRank() <= 0
                    || !ranks.add(candidate.getPvRank()) || candidate.getMoveUci() == null
                    || !candidate.getMoveUci().matches("[a-h][1-8][a-h][1-8][qrbn]?")
                    || !ucis.add(candidate.getMoveUci())) {
                throw new IllegalArgumentException("Invalid or duplicate candidate rank/UCI");
            }
            if (legal != null && !legal.containsKey(candidate.getMoveUci())) {
                throw new IllegalArgumentException("Candidate is not legal in root FEN");
            }
        }
        if (storedLegalCount != null && candidates.size() > storedLegalCount) {
            throw new IllegalArgumentException("More candidates than legal moves");
        }
        var sorted = candidates.stream().sorted(Comparator.comparingInt(Input::getPvRank)).toList();
        var best = sorted.stream().filter(c -> c.getPvRank() == 1).findFirst().orElse(null);
        var second = sorted.stream().filter(c -> c.getPvRank() == 2).findFirst().orElse(null);
        var gapReasons = comparisonReasons(best, second);
        if (second == null) gapReasons.add(MISSING_RANK_TWO);
        Long gap = gapReasons.isEmpty() ? (long) best.getEvalCp() - second.getEvalCp() : null;
        boolean inconsistentOrder = false;
        for (int i = 1; i < sorted.size(); i++) {
            if (comparisonReasons(sorted.get(i - 1), sorted.get(i)).contains(INCONSISTENT_RANKING)) {
                inconsistentOrder = true;
            }
        }
        var allReasons = EnumSet.noneOf(UnknownReason.class);
        if (sorted.isEmpty()) allReasons.add(NO_CANDIDATES);
        Integer acceptable = sorted.isEmpty() ? null : 0;
        List<Ranked<T>> ranked = new ArrayList<>(sorted.size());
        for (var candidate : sorted) {
            var reasons = comparisonReasons(best, candidate);
            if (inconsistentOrder) reasons.add(INCONSISTENT_RANKING);
            Long loss = reasons.isEmpty() ? (long) best.getEvalCp() - candidate.getEvalCp() : null;
            ranked.add(new Ranked<>(candidate, loss, reasons));
            if (loss == null) acceptable = null;
            else if (acceptable != null && policy.acceptable(loss)) acceptable++;
            allReasons.addAll(reasons);
        }
        return new CandidateScores<>(board, legal, ranked, gap, gapReasons, acceptable,
                legal == null ? null : legal.keySet().equals(ucis), allReasons);
    }

    private static EnumSet<UnknownReason> comparisonReasons(Input best, Input candidate) {
        var reasons = EnumSet.noneOf(UnknownReason.class);
        if (best == null) reasons.add(MISSING_RANK_ONE);
        if (best != null) scoreReasons(best, reasons);
        if (candidate != null) scoreReasons(candidate, reasons);
        if (best != null && candidate != null) {
            if (best.getDepth() != null && candidate.getDepth() != null && !best.getDepth().equals(candidate.getDepth())) {
                reasons.add(DEPTH_MISMATCH);
            }
            if (best.getEvalCp() != null && candidate.getEvalCp() != null && candidate.getEvalCp() > best.getEvalCp()) {
                reasons.add(INCONSISTENT_RANKING);
            }
        }
        return reasons;
    }

    private static void scoreReasons(Input candidate, Set<UnknownReason> reasons) {
        if (candidate.getEvalCp() == null) reasons.add(MISSING_CP_SCORE);
        if (candidate.getMateIn() != null) reasons.add(MATE_SCORE);
        if (candidate.getScoreBound() != ScoreBound.EXACT) reasons.add(NON_EXACT_SCORE);
        if (candidate.getDepth() == null || candidate.getDepth() <= 0) reasons.add(MISSING_DEPTH);
    }
}
