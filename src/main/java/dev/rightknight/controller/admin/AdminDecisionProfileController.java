package dev.rightknight.controller.admin;

import dev.rightknight.analysis.GameDecisionDiagnosticReport;
import dev.rightknight.analysis.GameDecisionIndex;
import dev.rightknight.service.DecisionProfileService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.HashSet;
import java.util.Optional;
import java.util.Set;

@RestController
public class AdminDecisionProfileController {
    private final DecisionProfileService profiles;

    public AdminDecisionProfileController(DecisionProfileService profiles) {
        this.profiles = profiles;
    }

    @GetMapping(value = "/admin/games/{gameId}/decision-profile.json", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<GameDecisionDiagnosticReport> export(@PathVariable String gameId,
            @RequestParam long gameAnalysisId, @RequestParam(defaultValue = "5") int topPvLimit,
            @RequestParam(required = false) String plies) {
        if (topPvLimit < 1) return ResponseEntity.badRequest().build();
        if (plies == null) {
            return download(profiles.exportGame(gameId, gameAnalysisId, topPvLimit), "decision-profile-" + gameAnalysisId);
        }
        Set<Integer> selected = new HashSet<>();
        for (String token : plies.split(",", -1)) {
            String number = token.trim();
            if (!number.matches("[0-9]+")) return ResponseEntity.badRequest().build();
            try {
                int ply = Integer.parseInt(number);
                if (ply < 1) return ResponseEntity.badRequest().build();
                selected.add(ply);
            } catch (NumberFormatException ex) {
                return ResponseEntity.badRequest().build();
            }
        }
        return download(profiles.exportGame(gameId, gameAnalysisId, topPvLimit, selected),
                "decision-profile-" + gameAnalysisId + "-selected");
    }

    @GetMapping(value = "/admin/games/{gameId}/decision-index.json", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<GameDecisionIndex> index(@PathVariable String gameId, @RequestParam long gameAnalysisId) {
        return download(profiles.exportIndex(gameId, gameAnalysisId), "decision-index-" + gameAnalysisId);
    }

    private static <T> ResponseEntity<T> download(Optional<T> report, String filename) {
        return report.map(value -> ResponseEntity.ok()
                        .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + ".json\"")
                        .body(value))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }
}
