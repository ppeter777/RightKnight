package dev.rightknight.repository;

import dev.rightknight.model.GameMoveAnalysisEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Set;
import org.springframework.data.jpa.repository.Query;
import dev.rightknight.model.attack.AttackSnapshot;

public interface GameMoveAnalysisRepository
        extends JpaRepository<GameMoveAnalysisEntity, Long> {
    GameMoveAnalysisEntity findByGameMoveId(Long moveId);
    List<GameMoveAnalysisEntity> findByGameAnalysis_Id(long runId);

    @Query("select a from GameMoveAnalysisEntity a where a.gameAnalysis.id = :runId and a.gameMove.ply in :plies")
    List<GameMoveAnalysisEntity> findForPlies(long runId, Set<Integer> plies);

    interface IndexRoot {
        Long getMoveId();
        Long getAnalysisId();
        Integer getLegalMovesCount();
        Boolean getInCheck();
        Boolean getPreviousMoveCapture();
        Integer getCaptureMovesCount();
        Integer getRecaptureMovesCount();
        Integer getAttackFeaturesVersion();
        AttackSnapshot getSnapshot();
    }

    @Query("""
            select a.gameMove.id as moveId, a.id as analysisId, a.legalMovesCount as legalMovesCount,
                   a.captureMovesCount as captureMovesCount, a.recaptureMovesCount as recaptureMovesCount,
                   a.previousMoveCapture as previousMoveCapture, a.inCheck as inCheck, a.attackFeaturesVersion as attackFeaturesVersion,
                   a.attackSnapshotBefore as snapshot
            from GameMoveAnalysisEntity a where a.gameAnalysis.id = :runId
            """)
    List<IndexRoot> findIndexRoots(long runId);
}
