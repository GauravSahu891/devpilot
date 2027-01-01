#!/bin/bash
set -e

BASE="src/main/java/devpilot/backend"

mkdir -p "$BASE/services/analysis" "$BASE/controllers" "$BASE/dto/analysis"

cat > "$BASE/dto/analysis/FixPreviewRequest.java" <<'JAVA'
package devpilot.backend.dto.analysis;

import jakarta.validation.constraints.NotBlank;

public record FixPreviewRequest(
        @NotBlank String filePath,
        @NotBlank String instruction
) {}
JAVA

cat > "$BASE/services/analysis/CodeAnalysisService.java" <<'JAVA'
package devpilot.backend.services.analysis;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import devpilot.backend.dto.analysis.FixPreviewRequest;
import devpilot.backend.entity.Repository;
import devpilot.backend.entity.User;
import devpilot.backend.services.RepoService;
import devpilot.backend.services.UserService;
import devpilot.backend.services.github.GithubApiClient;
import devpilot.backend.services.indexing.CodeFileFilter;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.stereotype.Service;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class CodeAnalysisService {

    private final ChatModel chatModel;
    private final RepoService repoService;
    private final UserService userService;
    private final GithubApiClient githubApiClient;
    private final CodeFileFilter codeFileFilter;
    private final ObjectMapper objectMapper;

    private static final int MAX_FILES = 30;
    private static final int MAX_FILE_CHARS = 12000;
    private static final int MAX_TOTAL_CHARS = 100000;

    private ChatClient chatClient() {
        return ChatClient.builder(chatModel).build();
    }

    public JsonNode detectBugs(UUID repoId, UUID userId) {
        String source = loadRepositorySource(repoId, userId);

        String prompt = """
                You are a senior software engineer performing a careful code review.

                Find real and actionable bugs in the supplied repository source.
                Check logic errors, null handling, incorrect conditions, exception
                handling, security mistakes and runtime risks.

                Do not invent bugs. If evidence is insufficient, say so.
                Line numbers must refer to the supplied numbered source lines.
                Do not claim that code was executed or tested.

                Return ONLY valid JSON in this format:
                {
                  "summary": "short summary",
                  "findings": [
                    {
                      "title": "bug title",
                      "severity": "CRITICAL|HIGH|MEDIUM|LOW",
                      "filePath": "path",
                      "lineNumber": 1,
                      "description": "what is wrong",
                      "impact": "possible impact",
                      "suggestedFix": "how to fix it",
                      "confidence": "HIGH|MEDIUM|LOW"
                    }
                  ]
                }

                Repository source:
                """ + source;

        return askJson(prompt);
    }

    public JsonNode suggestOptimizations(UUID repoId, UUID userId) {
        String source = loadRepositorySource(repoId, userId);

        String prompt = """
                You are a senior performance engineer reviewing source code.

                Identify meaningful opportunities to improve runtime performance,
                memory usage, database access, network calls, algorithms and
                maintainability where there is a measurable engineering benefit.

                Do not suggest cosmetic changes as performance improvements.
                Complexity values must be labelled as estimates when uncertain.
                Do not invent benchmarks or claim code was executed.

                Return ONLY valid JSON:
                {
                  "summary": "short summary",
                  "suggestions": [
                    {
                      "title": "suggestion title",
                      "filePath": "path",
                      "lineNumber": 1,
                      "currentApproach": "current implementation",
                      "suggestedApproach": "better implementation",
                      "timeComplexityBefore": "estimate or unknown",
                      "timeComplexityAfter": "estimate or unknown",
                      "spaceComplexityBefore": "estimate or unknown",
                      "spaceComplexityAfter": "estimate or unknown",
                      "tradeoffs": "possible tradeoffs",
                      "confidence": "HIGH|MEDIUM|LOW"
                    }
                  ]
                }

                Repository source:
                """ + source;

        return askJson(prompt);
    }

    public JsonNode previewFix(
            UUID repoId,
            UUID userId,
            FixPreviewRequest request
    ) {
        Repository repo = repoService.requireOwned(repoId, userId);

        User user = userService.requiredById(userId);
        String token = userService.decryptAccessToken(user);

        String path = request.filePath().replace('\\', '/');

        if (path.startsWith("/") || path.contains("../")
                || path.equals("..")) {
            throw new IllegalArgumentException("Invalid file path");
        }

        String content = githubApiClient.getFileContent(
                token, repo.getOwner(), repo.getName(), path
        );

        if (content == null) {
            throw new IllegalArgumentException("File not found in GitHub repository");
        }

        if (content.length() > MAX_FILE_CHARS) {
            throw new IllegalArgumentException("File is too large for fix preview");
        }

        String numbered = numberLines(content);

        String prompt = """
                You are a careful software engineer preparing a proposed code fix.

                Repository: %s
                File: %s

                User's requested change:
                %s

                Existing source:
                %s

                Return ONLY valid JSON:
                {
                  "filePath": "%s",
                  "summary": "what the fix changes",
                  "unifiedDiff": "unified diff text",
                  "replacementContent": "complete replacement file content",
                  "risks": ["possible risks"],
                  "testsToRun": ["recommended tests"],
                  "requiresReview": true
                }

                Rules:
                - Preserve unrelated code.
                - Do not claim the patch was applied or tested.
                - Include the complete replacement file content.
                - If the requested change is unsafe or unclear, explain that.
                - This is a preview only. Never claim approval.
                """.formatted(
                    repo.getFullName(),
                    path,
                    request.instruction(),
                    numbered,
                    path
                );

        return askJson(prompt);
    }

    private String loadRepositorySource(UUID repoId, UUID userId) {
        Repository repo = repoService.requireOwned(repoId, userId);

        User user = userService.requiredById(userId);
        String token = userService.decryptAccessToken(user);

        Map<String, Object> treeResponse = githubApiClient.getRepoTree(
                token,
                repo.getOwner(),
                repo.getName(),
                repo.getDefaultBranch()
        );

        Object treeObject = treeResponse.get("tree");

        if (!(treeObject instanceof List<?> tree)) {
            throw new IllegalStateException("Could not read repository tree");
        }

        List<String> files = new ArrayList<>();
        int totalChars = 0;

        for (Object item : tree) {
            if (!(item instanceof Map<?, ?> entry)) {
                continue;
            }

            if (!"blob".equals(String.valueOf(entry.get("type")))) {
                continue;
            }

            Object pathValue = entry.get("path");
            Object shaValue = entry.get("sha");
            Object sizeValue = entry.get("size");

            if (pathValue == null || shaValue == null) {
                continue;
            }

            String path = String.valueOf(pathValue);
            long size = sizeValue instanceof Number n ? n.longValue() : 0;

            if (!codeFileFilter.isEligible(path, size, MAX_FILE_CHARS * 4L)) {
                continue;
            }

            String content = githubApiClient.getFileContentBySha(
                    token,
                    repo.getOwner(),
                    repo.getName(),
                    String.valueOf(shaValue)
            );

            if (content == null || content.isBlank()) {
                continue;
            }

            if (content.length() > MAX_FILE_CHARS) {
                continue;
            }

            String numbered = "FILE: " + path + "\n" + numberLines(content);

            if (totalChars + numbered.length() > MAX_TOTAL_CHARS) {
                break;
            }

            files.add(numbered);
            totalChars += numbered.length();

            if (files.size() >= MAX_FILES) {
                break;
            }
        }

        if (files.isEmpty()) {
            throw new IllegalStateException("No eligible source files found");
        }

        return String.join("\n\n--------------------\n\n", files);
    }

    private String numberLines(String content) {
        String[] lines = content.split("\\R", -1);
        StringBuilder result = new StringBuilder();

        for (int i = 0; i < lines.length; i++) {
            result.append(i + 1).append(": ").append(lines[i]).append('\n');
        }

        return result.toString();
    }

    private JsonNode askJson(String prompt) {
        try {
            String response = chatClient()
                    .prompt()
                    .system("Return only valid JSON. Do not use Markdown fences.")
                    .user(prompt)
                    .call()
                    .content();

            if (response == null || response.isBlank()) {
                throw new IllegalStateException("AI returned an empty response");
            }

            String cleaned = response.trim();

            if (cleaned.startsWith("```")) {
                cleaned = cleaned.replaceFirst("^```(?:json)?\\s*", "");
                cleaned = cleaned.replaceFirst("\\s*```$", "");
            }

            return objectMapper.readTree(cleaned);

        } catch (Exception e) {
            throw new IllegalStateException(
                    "Code analysis failed: " + e.getMessage(), e
            );
        }
    }
}
JAVA

cat > "$BASE/controllers/CodeAnalysisController.java" <<'JAVA'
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
JAVA

echo "AI Code Intelligence files created."
echo "Running Maven compile..."

mvn clean compile
