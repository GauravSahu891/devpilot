package devpilot.backend.controllers;

import java.util.UUID;

import devpilot.backend.dto.analysis.FixPreviewRequest;
import devpilot.backend.security.CurrentUser;
import devpilot.backend.services.analysis.CodeAnalysisService;

import jakarta.validation.Valid;

import lombok.RequiredArgsConstructor;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/analysis")
@RequiredArgsConstructor
public class CodeAnalysisController {

    private final CodeAnalysisService codeAnalysisService;
    private final CurrentUser currentUser;

    @PostMapping("/{repoId}/bugs")
    public ResponseEntity<?> detectBugs(@PathVariable UUID repoId) {
        UUID userId = currentUser.require().getId();

        return ResponseEntity.ok(
                codeAnalysisService.detectBugs(repoId, userId)
        );
    }

    @PostMapping("/{repoId}/optimizations")
    public ResponseEntity<?> optimize(@PathVariable UUID repoId) {
        UUID userId = currentUser.require().getId();

        return ResponseEntity.ok(
                codeAnalysisService.suggestOptimizations(repoId, userId)
        );
    }

    @PostMapping("/{repoId}/fix-preview")
    public ResponseEntity<?> previewFix(
            @PathVariable UUID repoId,
            @Valid @RequestBody FixPreviewRequest request
    ) {
        UUID userId = currentUser.require().getId();

        return ResponseEntity.ok(
                codeAnalysisService.previewFix(repoId, userId, request)
        );
    }
}
