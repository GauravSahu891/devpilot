package devpilot.backend.dto.analysis;

import jakarta.validation.constraints.NotBlank;

public record FixPreviewRequest(
        @NotBlank String filePath,
        @NotBlank String instruction
) {}
