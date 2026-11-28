package dev.rightknight.controller.admin;

import dev.rightknight.analysis.GameDecisionDiagnosticReport;
import dev.rightknight.analysis.GameDecisionIndex;
import dev.rightknight.analysis.DirectRelationEvents.Status;
import dev.rightknight.security.SecurityConfig;
import dev.rightknight.service.DecisionProfileService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(AdminDecisionProfileController.class)
@Import(SecurityConfig.class)
class AdminDecisionProfileControllerTest {
    @Autowired MockMvc mvc;
    @MockitoBean DecisionProfileService service;
    private static final String PATH = "/admin/games/demo/decision-profile.json";

    @Test
    void onlyAdminMayDownloadTheSelectedRun() throws Exception {
        mvc.perform(get(PATH).param("gameAnalysisId", "17")).andExpect(status().is3xxRedirection());
        mvc.perform(get(PATH).session(session("ROLE_USER")).param("gameAnalysisId", "17")).andExpect(status().isForbidden());
        var admin = session("ROLE_ADMIN");
        mvc.perform(get(PATH).session(admin)).andExpect(status().isBadRequest());
        mvc.perform(get(PATH).session(admin).param("gameAnalysisId", "17").param("topPvLimit", "0"))
                .andExpect(status().isBadRequest());
        mvc.perform(get(PATH).session(admin).param("gameAnalysisId", "18")).andExpect(status().isNotFound());
        when(service.exportGame("demo", 17, 5)).thenReturn(Optional.of(new GameDecisionDiagnosticReport(null, List.of())));
        mvc.perform(get(PATH).session(admin).param("gameAnalysisId", "17"))
                .andExpect(status().isOk()).andExpect(content().contentTypeCompatibleWith("application/json"))
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"decision-profile-17.json\""))
                .andExpect(jsonPath("$.positions").isArray());
    }

    @Test
    void validatesTheWholeSelectionAndNormalizesDuplicatePlies() throws Exception {
        var admin = session("ROLE_ADMIN");
        for (String invalid : List.of("", " ", "0", "-2", "1,0", "1,,2", "2,", "a", "2147483648")) {
            mvc.perform(get(PATH).session(admin).param("gameAnalysisId", "17").param("plies", invalid))
                    .andExpect(status().isBadRequest());
        }
        when(service.exportGame("demo", 17, 1, Set.of(4, 7))).thenReturn(Optional.of(new GameDecisionDiagnosticReport(null, List.of())));
        mvc.perform(get(PATH).session(admin).param("gameAnalysisId", "17").param("topPvLimit", "1").param("plies", "7, 4,7"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"decision-profile-17-selected.json\""));
        mvc.perform(get(PATH).session(admin).param("gameAnalysisId", "17").param("plies", "999")).andExpect(status().isNotFound());
    }

    @Test
    void indexIsAdminOnlyAndHasNoPlayedMovesOrCandidateLines() throws Exception {
        String path = "/admin/games/demo/decision-index.json";
        var admin = session("ROLE_ADMIN");
        mvc.perform(get(path).param("gameAnalysisId", "17")).andExpect(status().is3xxRedirection());
        mvc.perform(get(path).session(session("ROLE_USER")).param("gameAnalysisId", "17")).andExpect(status().isForbidden());
        mvc.perform(get(path).session(admin)).andExpect(status().isBadRequest());
        mvc.perform(get(path).session(admin).param("gameAnalysisId", "18")).andExpect(status().isNotFound());
        var row = new GameDecisionIndex.Position(1, 1, "WHITE", "fen", 20, false, 3, 2, 15L, false,
                Status.AVAILABLE, 0, Status.AVAILABLE, List.of(), Set.of(), Set.of());
        when(service.exportIndex("demo", 17)).thenReturn(Optional.of(new GameDecisionIndex(null, List.of(row))));
        mvc.perform(get(path).session(admin).param("gameAnalysisId", "17")).andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"decision-index-17.json\""))
                .andExpect(jsonPath("$.positions[0].ply").value(1)).andExpect(jsonPath("$.positions[0].acceptable").value(2))
                .andExpect(jsonPath("$..played").doesNotExist()).andExpect(jsonPath("$..moveTimeMs").doesNotExist())
                .andExpect(jsonPath("$..candidateEvidence").doesNotExist()).andExpect(jsonPath("$..pvUci").doesNotExist())
                .andExpect(jsonPath("$..moveUci").doesNotExist());
    }

    private MockHttpSession session(String role) {
        var session = new MockHttpSession();
        var auth = new UsernamePasswordAuthenticationToken("tester", null, List.of(new SimpleGrantedAuthority(role)));
        session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, new SecurityContextImpl(auth));
        return session;
    }
}
