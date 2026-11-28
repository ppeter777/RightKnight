package dev.rightknight.service;

import dev.rightknight.analysis.DirectRelationEventCalculator;
import dev.rightknight.analysis.DirectRelationEvents;
import dev.rightknight.analysis.PinEvents;
import dev.rightknight.analysis.LineAccess;
import dev.rightknight.model.GameMoveAnalysisCandidateEntity;
import dev.rightknight.repository.GameMoveAnalysisCandidateRepository;
import dev.rightknight.repository.GameMoveAnalysisRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;

@Service
@RequiredArgsConstructor
public class DirectRelationEventService {
    private final GameMoveAnalysisRepository analyses;
    private final GameMoveAnalysisCandidateRepository candidates;

    public record Candidate(int pvRank, DirectRelationEvents events) {}
    public record Report(PinEvents.Position pinsBefore, LineAccess.Position lineAccessBefore, DirectRelationEvents played, List<Candidate> candidates) {
        public Report {
            if (pinsBefore == null) pinsBefore = PinEvents.Position.unavailable(DirectRelationEvents.Status.MISSING_DATA);
            if (lineAccessBefore == null) lineAccessBefore = LineAccess.Position.unavailable(DirectRelationEvents.Status.MISSING_DATA);
            candidates = List.copyOf(candidates);
        }
    }

    @Transactional(readOnly = true)
    public Report assess(long analysisId) {
        var analysis = analyses.findById(analysisId)
                .orElseThrow(() -> new IllegalArgumentException("Unknown move analysis: " + analysisId));
        var root = analysis.getAttackSnapshotBefore();
        var graph = DirectRelationEventCalculator.at(root, analysis.getGameMove().getFenBefore());
        var stored = candidates.findByGameMoveAnalysis_IdOrderByPvRankAsc(analysisId);
        String uci = analysis.getGameMove().getUci();
        var pv = stored.stream().filter(c -> Objects.equals(c.getMoveUci(), uci)).map(GameMoveAnalysisCandidateEntity::getPvUci)
                .filter(Objects::nonNull).findFirst().orElse(null);
        var played = graph.calculate(uci, analysis.getPlayedAttackDelta(), pv);
        var alternatives = stored.stream()
                .map(candidate -> new Candidate(candidate.getPvRank(),
                        graph.calculate(candidate.getMoveUci(), candidate.getAttackDelta(), candidate.getPvUci())))
                .toList();
        return new Report(graph.pins(), graph.lines(), played, alternatives);
    }
}
