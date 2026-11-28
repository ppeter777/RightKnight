package dev.rightknight.repository;

import dev.rightknight.model.GameMoveAnalysisCandidateEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Set;
import org.springframework.data.jpa.repository.Query;
import dev.rightknight.analysis.CandidateScores;

public interface GameMoveAnalysisCandidateRepository extends JpaRepository<GameMoveAnalysisCandidateEntity, Long> {
    List<GameMoveAnalysisCandidateEntity> findByGameMoveAnalysis_IdOrderByPvRankAsc(Long analysisId);
    List<GameMoveAnalysisCandidateEntity> findByGameMoveAnalysis_GameAnalysis_IdOrderByPvRankAsc(long runId);

    @Query("""
            select c from GameMoveAnalysisCandidateEntity c
            where c.gameMoveAnalysis.gameAnalysis.id = :runId and c.gameMoveAnalysis.gameMove.ply in :plies
            order by c.pvRank
            """)
    List<GameMoveAnalysisCandidateEntity> findForPlies(long runId, Set<Integer> plies);

    interface IndexScore extends CandidateScores.Input {
        Long getAnalysisId();
        Boolean getCapture();
        Boolean getRecapture();
        boolean getDeltaStored();
    }

    @Query("""
            select c.gameMoveAnalysis.id as analysisId, c.pvRank as pvRank, c.moveUci as moveUci,
                   c.evalCp as evalCp, c.mateIn as mateIn, c.depth as depth, c.scoreBound as scoreBound,
                   c.capture as capture, c.recapture as recapture,
                   case when c.attackDelta is null then false else true end as deltaStored
            from GameMoveAnalysisCandidateEntity c where c.gameMoveAnalysis.gameAnalysis.id = :runId
            order by c.pvRank
            """)
    List<IndexScore> findIndexScores(long runId);
}
