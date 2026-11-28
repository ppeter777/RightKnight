package dev.rightknight.service;

import dev.rightknight.analysis.DirectRelationEvents.Status;
import dev.rightknight.analysis.SquareControlEvents.Reason;
import dev.rightknight.model.GameMoveAnalysisCandidateEntity;
import dev.rightknight.model.GameMoveAnalysisEntity;
import dev.rightknight.model.GameMoveEntity;
import dev.rightknight.model.attack.AttackDelta;
import dev.rightknight.repository.GameMoveAnalysisCandidateRepository;
import dev.rightknight.repository.GameMoveAnalysisRepository;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DirectRelationEventServiceTest {
    @Test
    void readsPlayedAndRankedCandidateDeltasIndependentlyFromOneRoot() {
        var move = new GameMoveEntity();
        move.setFenBefore("6qk/2p1rb2/8/8/R7/2N5/8/2R4K w - - 0 1");
        move.setUci("c3d5");
        var context = new MoveContextCalculator().calculate(move, null);
        var playedDelta = context.legalMoveFeatures().get("c3d5").attackDelta();
        var alternate = context.legalMoveFeatures().get("c3b1").attackDelta();
        var analysis = new GameMoveAnalysisEntity();
        analysis.setGameMove(move);
        analysis.setAttackSnapshotBefore(context.attackSnapshotBefore());
        analysis.setPlayedAttackDelta(playedDelta);

        var analyses = mock(GameMoveAnalysisRepository.class);
        var candidates = mock(GameMoveAnalysisCandidateRepository.class);
        when(analyses.findById(17L)).thenReturn(Optional.of(analysis));
        when(candidates.findByGameMoveAnalysis_IdOrderByPvRankAsc(17L)).thenReturn(List.of(
                candidate(1, "c3b1", alternate), candidate(2, "c3d5", playedDelta), candidate(3, "c3a2", null)));

        var report = new DirectRelationEventService(analyses, candidates).assess(17L);
        assertEquals(List.of(1, 2, 3), report.candidates().stream().map(DirectRelationEventService.Candidate::pvRank).toList());
        assertEquals(Status.AVAILABLE, report.pinsBefore().status());
        assertEquals(Status.AVAILABLE, report.played().pins().status());
        assertEquals(Status.AVAILABLE, report.candidates().getFirst().events().pins().tactics().status());
        assertEquals(Status.MISSING_DATA, report.candidates().get(2).events().pins().status());
        var first = report.candidates().getFirst().events();
        assertEquals(Status.AVAILABLE, first.status());
        assertEquals("c3b1", first.moveUci());
        assertTrue(first.targets().stream().noneMatch(t -> t.id().equals("e7")));
        assertTrue(report.played().targets().stream().anyMatch(t -> t.id().equals("e7")));
        assertTrue(report.played().batteries().changes().stream().anyMatch(c -> c.square().equals("d5")));
        assertTrue(first.batteries().changes().stream().noneMatch(c -> c.square().equals("d5")));
        assertTrue(first.squareControl().changes().stream().anyMatch(c -> c.square().equals("b1")));
        var candidateCenter = first.squareControl().changes().stream()
                .filter(c -> c.square().equals("d5")).findFirst().orElseThrow();
        assertEquals(List.of(Reason.CENTER), candidateCenter.reasons());
        assertNull(candidateCenter.after());
        var playedCenter = report.played().squareControl().changes().stream()
                .filter(c -> c.square().equals("d5")).findFirst().orElseThrow();
        assertEquals(List.of(Reason.OCCUPANCY_CHANGED, Reason.CENTER), playedCenter.reasons());
        assertEquals("c3", playedCenter.after().id());
        assertEquals(Status.MISSING_DATA, report.candidates().get(2).events().squareControl().status());
        assertTrue(report.played().undefendedPieces().changes().stream().anyMatch(c -> c.target().id().equals("e7")));
        assertTrue(first.undefendedPieces().changes().stream().noneMatch(c -> c.target().id().equals("e7")));
        assertEquals(Status.MISSING_DATA, report.candidates().get(2).events().undefendedPieces().status());
        assertTrue(report.played().valuableAttacks().added().stream().anyMatch(a -> a.target().id().equals("e7")));
        assertTrue(first.valuableAttacks().added().isEmpty());
        assertEquals(Status.MISSING_DATA, report.candidates().get(2).events().valuableAttacks().status());
        var movedKnight = report.played().movedIntoAttack().changes().getFirst();
        assertEquals("d5", movedKnight.target().after().square());
        assertTrue(first.movedIntoAttack().changes().isEmpty());
        assertEquals(Status.MISSING_DATA, report.candidates().get(2).events().movedIntoAttack().status());
        var discovered = report.played().discoveredAttacks().added().getFirst();
        assertEquals("c1", discovered.attacker().id());
        assertEquals("c7", discovered.target().id());
        assertEquals("c3", discovered.mover().id());
        assertEquals(discovered.attacker(), first.discoveredAttacks().added().getFirst().attacker());
        assertEquals(Status.MISSING_DATA, report.candidates().get(2).events().discoveredAttacks().status());
        var knightFork = report.played().forks().added().stream().filter(f -> f.attacker().id().equals("c3"))
                .findFirst().orElseThrow();
        assertEquals(List.of("c7", "e7"), knightFork.targets().stream().map(t -> t.piece().id()).toList());
        assertTrue(first.forks().added().stream().noneMatch(f -> f.attacker().id().equals("c3")));
        assertEquals(Status.MISSING_DATA, report.candidates().get(2).events().forks().status());
        assertEquals(2, report.played().combinedAttacks().added().getFirst().distinctTargetCount());
        assertTrue(first.combinedAttacks().added().isEmpty());
        assertEquals(Status.MISSING_DATA, report.candidates().get(2).events().combinedAttacks().status());
        assertEquals(report.played(), report.candidates().get(1).events());
        assertEquals(Status.MISSING_DATA, report.candidates().get(2).events().status());
    }

    private static GameMoveAnalysisCandidateEntity candidate(int rank, String uci, AttackDelta delta) {
        var candidate = new GameMoveAnalysisCandidateEntity();
        candidate.setPvRank(rank);
        candidate.setMoveUci(uci);
        candidate.setAttackDelta(delta);
        return candidate;
    }
}
