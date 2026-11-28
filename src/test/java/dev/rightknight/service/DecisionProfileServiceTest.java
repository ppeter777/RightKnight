package dev.rightknight.service;

import dev.rightknight.analysis.*;
import dev.rightknight.analysis.DecisionProfile.*;
import dev.rightknight.engine.EngineCandidate;
import dev.rightknight.model.*;
import dev.rightknight.repository.*;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

@DataJpaTest(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({DecisionProfileService.class, MoveAnalysisPersistenceService.class, MoveContextCalculator.class,
        ComplexityAssessmentCalculator.class, PositionComplexityCalculator.class, MoveFeatureClassifier.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class DecisionProfileServiceTest {
    @Autowired DecisionProfileService service;
    @Autowired MoveAnalysisPersistenceService persistence;
    @Autowired GameRepository games;
    @Autowired GameMoveRepository moves;
    @Autowired GameAnalysisRepository runs;
    @Autowired GameMoveAnalysisRepository analyses;
    @Autowired EntityManagerFactory emf;

    @Test
    void exportsOneRunAcrossBothSidesAndKeepsThePlayedChoiceOutsideTheDecision() {
        var game = new GameEntity();
        game.setId(UUID.randomUUID().toString());
        games.save(game);
        String start = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1";
        String next = "rnbqkbnr/pppppppp/8/8/4P3/8/PPPP1PPP/RNBQKBNR b KQkq e3 0 1";
        var first = move(game, 1, "e2e4", start, next);
        var second = move(game, 2, "e7e5", next, null);
        var run = run(game);
        var other = run(game);
        var a = new GameMoveAnalysisEntity();
        a.setGameAnalysis(run);
        a.setGameMove(first);
        a.setLegalMovesCount(20);
        a = persistence.save(a, List.of(candidate(2, "d2d4", 11), candidate(1, "e2e4", 26)), null);
        var b = new GameMoveAnalysisEntity();
        b.setGameAnalysis(other);
        b.setGameMove(second);
        persistence.save(b, List.of(candidate(1, "e7e5", 20)), first);

        var statistics = emf.unwrap(SessionFactory.class).getStatistics();
        statistics.clear();
        var report = service.exportGame(game.getId(), run.getId(), 1).orElseThrow();
        assertEquals(4, statistics.getPrepareStatementCount());
        assertEquals(2, report.positions().size());
        assertEquals(1, report.metadata().missingAnalysisCount());
        var row = report.positions().getFirst();
        var decision = row.decision();
        assertEquals(2, decision.assessment().analyzedCandidateCount());
        assertEquals(1, decision.assessment().window().observedCandidateCount());
        assertEquals(false, decision.assessment().candidateSetComplete());
        assertEquals(1.0, decision.assessment().complexityFactor());
        assertEquals(List.of("e2e4", "d2d4"), decision.candidateEvidence().stream().map(CandidateEvidence::moveUci).toList());
        assertEquals(row.played().playedEvents(), decision.candidateEvidence().getFirst().events());
        assertEquals(3, decision.source().snapshotSchemaVersion());
        var missing = report.positions().getLast().decision();
        assertNull(missing.assessment());
        assertEquals(HistoryStatus.AVAILABLE, missing.root().previousMove().status());
        assertTrue(missing.issues().stream().anyMatch(i -> i.code() == IssueCode.MISSING_MOVE_ANALYSIS));
        assertNull(row.played().moveTimeMs());
        assertTrue(service.exportGame("some-other-game", run.getId(), 1).isEmpty());
        var expanded = service.exportGame(game.getId(), run.getId(), 5).orElseThrow().positions().getFirst().decision();
        assertEquals(decision.candidateEvidence(), expanded.candidateEvidence());
        assertEquals(decision.assessment().explanations(), expanded.assessment().explanations());

        statistics.clear();
        var selected = service.exportGame(game.getId(), run.getId(), 1, Set.of(2)).orElseThrow();
        // The only heavy records in this run belong to ply 1.
        assertEquals(0, statistics.getEntityStatistics(GameMoveAnalysisEntity.class.getName()).getLoadCount());
        assertEquals(0, statistics.getEntityStatistics(GameMoveAnalysisCandidateEntity.class.getName()).getLoadCount());
        assertEquals(List.of(report.positions().getLast()), selected.positions());
        assertEquals(2, selected.metadata().importedMoveCount());
        assertEquals(1, selected.metadata().exportedPositionCount());
        assertEquals(1, selected.metadata().missingAnalysisCount());
        assertTrue(service.exportGame(game.getId(), run.getId(), 1, Set.of(1, 77)).isEmpty());

        statistics.clear();
        var index = service.exportIndex(game.getId(), run.getId()).orElseThrow();
        assertEquals(4, statistics.getPrepareStatementCount());
        assertEquals(0, statistics.getEntityStatistics(GameMoveAnalysisEntity.class.getName()).getLoadCount());
        assertEquals(0, statistics.getEntityStatistics(GameMoveAnalysisCandidateEntity.class.getName()).getLoadCount());
        assertEquals(2, index.metadata().importedMoveCount());
        var summary = index.positions().getFirst();
        assertEquals(decision.assessment().analyzedCandidateCount(), summary.observed());
        assertEquals(decision.assessment().acceptableCandidateCount(), summary.acceptable());
        assertEquals(decision.assessment().bestSecondGapCp(), summary.bestSecondGapCp());
        assertEquals(decision.assessment().candidateSetComplete(), summary.candidateSetComplete());
        assertEquals(decision.assessment().unknownReasons(), summary.unknownReasons());
        assertEquals(decision.assessment().gapUnknownReasons(), summary.gapUnknownReasons());
        assertEquals(decision.root().pins().pins().size(), summary.pinCount());
        assertEquals(decision.root().lineAccess().status(), summary.lineAccessStatus());
        assertEquals(List.of(IssueCode.MISSING_MOVE_ANALYSIS), index.positions().getLast().issues());
        assertNull(index.positions().getLast().pinCount());
        assertNull(index.positions().getLast().acceptable());
        assertTrue(service.exportIndex("some-other-game", run.getId()).isEmpty());

        first.setUci("c2c4");
        first.setMoveTimeMs(12345L);
        first.setClockAfterMs(10000L);
        moves.save(first);
        a.setLossCp(200);
        a.setPlayedMoveEvalCp(-300);
        a.setPlayedAttackDelta(null);
        analyses.save(a);
        game.setScore(1);
        games.save(game);
        var changed = service.exportGame(game.getId(), run.getId(), 1).orElseThrow().positions().getFirst();
        assertEquals(decision, changed.decision());
        assertEquals(summary, service.exportIndex(game.getId(), run.getId()).orElseThrow().positions().getFirst());
        assertEquals(LossCategory.CRITICAL_BLUNDER, changed.played().lossCategory());
        assertEquals(DirectRelationEvents.Status.MISSING_DATA, changed.played().playedEvents().status());

        a.setLegalMovesCount(19);
        analyses.save(a);
        var invalid = service.exportGame(game.getId(), run.getId(), 1).orElseThrow();
        var invalidIndex = service.exportIndex(game.getId(), run.getId()).orElseThrow().positions().getFirst();
        assertTrue(invalidIndex.issues().contains(IssueCode.INVALID_INPUT));
        assertNull(invalidIndex.acceptable());
        assertEquals(1, invalid.metadata().invalidInputCount());
        assertTrue(invalid.positions().getFirst().decision().issues().stream().anyMatch(i -> i.code() == IssueCode.INVALID_INPUT));
    }

    @Test
    void sparseSelectionPreservesHistoryAtImportGapsAndInconsistentTransitions() {
        var game = new GameEntity();
        game.setId(UUID.randomUUID().toString());
        games.save(game);
        var run = run(game);
        String white = "8/6k1/8/8/8/8/6K1/8 w - - 0 1";
        String black = "8/6k1/8/8/8/5K2/8/8 b - - 1 1";
        move(game, 1, "g2f3", white, black);
        move(game, 2, "g7f6", black, white);
        move(game, 4, "g7f6", black, black);
        var fifth = move(game, 5, "g2f3", white, black);
        fifth.setWhiteMove(true);
        moves.save(fifth);
        var full = service.exportGame(game.getId(), run.getId(), 5).orElseThrow();
        var result = service.exportGame(game.getId(), run.getId(), 5, Set.of(5, 2, 4)).orElseThrow();
        assertEquals(full.positions().subList(1, 4), result.positions());
        assertEquals(List.of(HistoryStatus.AVAILABLE, HistoryStatus.MISSING_HISTORY, HistoryStatus.INCONSISTENT_HISTORY),
                result.positions().stream().map(r -> r.decision().root().previousMove().status()).toList());
        var index = service.exportIndex(game.getId(), run.getId()).orElseThrow();
        assertTrue(index.positions().get(2).issues().contains(IssueCode.MISSING_HISTORY));
        assertTrue(index.positions().get(3).issues().contains(IssueCode.INCONSISTENT_HISTORY));
    }

    @Test
    void game54ExportsThePlayedCastleAndAllFiveStoredBranchesAtWindowOne() {
        var game = new GameEntity();
        game.setId(UUID.randomUUID().toString());
        games.save(game);
        String fen = "r1bqk2r/pp2nppp/2n1p3/1BPpP3/1b6/2N2N2/PPP2PPP/R1BQK2R b KQkq - 4 7";
        var move = move(game, 14, "e8g8", fen, null);
        move.setMoveNumber(7);
        moves.save(move);
        var run = run(game);
        var analysis = new GameMoveAnalysisEntity();
        analysis.setGameAnalysis(run);
        analysis.setGameMove(move);
        var ucis = List.of("b4c5", "c8d7", "e8g8", "h7h6", "a7a6");
        var alternatives = new ArrayList<EngineCandidate>();
        for (int i = 0; i < ucis.size(); i++) alternatives.add(candidate(i + 1, ucis.get(i), 20 - i));
        var saved = persistence.save(analysis, alternatives, null);

        var report = service.exportGame(game.getId(), run.getId(), 1).orElseThrow();
        var row = report.positions().getFirst();
        var decision = row.decision();
        assertEquals("decision-export-v3", report.metadata().exportSchemaVersion());
        assertEquals(DecisionProfile.VERSION, decision.schemaVersion());
        assertEquals(DirectRelationEventCalculator.MODEL_VERSION, report.metadata().eventRulesVersion());
        assertEquals(3, decision.root().pins().pins().size());
        assertEquals(ucis, decision.candidateEvidence().stream().map(CandidateEvidence::moveUci).toList());
        assertEquals(row.played().playedEvents(), decision.candidateEvidence().get(2).events());
        var castle = row.played().playedEvents().pins().changes().stream()
                .filter(c -> c.removal() == PinEvents.Removal.REAR_MOVED).findFirst().orElseThrow();
        assertEquals("e8", castle.before().rear().id());
        var bishopCapture = decision.candidateEvidence().getFirst().events().pins().changes().stream()
                .filter(c -> c.removal() == PinEvents.Removal.PINNER_MOVED).findFirst().orElseThrow();
        assertEquals("b4", bishopCapture.before().pinner().id());
        assertTrue(decision.candidateEvidence().get(3).events().pins().changes().isEmpty());

        saved.setPlayedAttackDelta(null);
        analyses.save(saved);
        var historical = service.exportGame(game.getId(), run.getId(), 1).orElseThrow().positions().getFirst();
        assertEquals(decision, historical.decision());
        assertEquals(DirectRelationEvents.Status.MISSING_DATA, historical.played().playedEvents().pins().status());
    }

    @Test
    void game55ExportsEverySavedPvFromOneRootAndMatchesThePlayedCapture() {
        var game = new GameEntity();
        game.setId(UUID.randomUUID().toString());
        games.save(game);
        var move = move(game, 60, "e6d5", "3r4/1b2k3/p1p1ppp1/3R3p/1PRP3P/5P2/1PN3P1/6K1 b - - 0 30", null);
        var run = run(game);
        var analysis = new GameMoveAnalysisEntity();
        analysis.setGameAnalysis(run);
        analysis.setGameMove(move);
        var pvs = List.of("c6d5 c4c7 d8d7", "e6d5 c4c3 e7d6 c2e1 d8b8 e1d3 b7c8",
                "d8d5 c2e3", "d8g8 d5a5", "d8b8 d5a5");
        var alternatives = new ArrayList<EngineCandidate>();
        for (int i = 0; i < pvs.size(); i++) alternatives.add(candidate(i + 1, pvs.get(i), 10 - i));
        persistence.save(analysis, alternatives, null);

        var row = service.exportGame(game.getId(), run.getId(), 1).orElseThrow().positions().getFirst();
        assertEquals(row, service.exportGame(game.getId(), run.getId(), 1, Set.of(60)).orElseThrow().positions().getFirst());
        var root = row.decision().root().lineAccess();
        assertEquals(8, root.files().size());
        var evidence = row.decision().candidateEvidence();
        assertEquals(5, evidence.size());
        assertTrue(evidence.stream().allMatch(c -> c.events().lineAccess().uses().savedPv().status()
                == DirectRelationEvents.Status.AVAILABLE));
        assertEquals(evidence.get(1).events().lineAccess(), row.played().playedEvents().lineAccess());
        var transfer = row.played().playedEvents().lineAccess().uses().savedPv().witnesses().stream()
                .filter(w -> w.move().uci().equals("b7c8")).findFirst().orElseThrow();
        assertEquals(3, transfer.sideMoves());
    }

    private GameAnalysisEntity run(GameEntity game) {
        var run = new GameAnalysisEntity();
        run.setGame(game);
        run.setMultiPv(5);
        return runs.save(run);
    }

    private GameMoveEntity move(GameEntity game, int ply, String uci, String before, String after) {
        var m = new GameMoveEntity();
        m.setGame(game);
        m.setPly(ply);
        m.setMoveNumber(1);
        m.setWhiteMove(ply == 1);
        m.setUci(uci);
        m.setFenBefore(before);
        m.setFenAfter(after);
        return moves.save(m);
    }

    private EngineCandidate candidate(int rank, String move, int cp) {
        var c = new EngineCandidate();
        c.setRank(rank);
        c.setPv(move);
        c.setEvalCp(cp);
        c.setDepth(20);
        return c;
    }
}
