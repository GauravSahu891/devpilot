package devpilot.backend.entity;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(
    name = "indexed_files",
    uniqueConstraints = {
        @UniqueConstraint(
            name = "uk_indexed_file_repo_path",
            columnNames = {"repository_id", "file_path"}
        )
    }
)
@Getter
@Setter
@NoArgsConstructor
public class IndexedFile {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "repository_id", nullable = false)
    private UUID repositoryId;

    @Column(name = "file_path", nullable = false, length = 1000)
    private String filePath;

    @Column(name = "file_sha", nullable = false, length = 100)
    private String fileSha;

    @Column(name = "chunk_count", nullable = false)
    private int chunkCount;

    @Column(name = "indexed_at", nullable = false)
    private Instant indexedAt;

    @PrePersist
    @PreUpdate
    protected void updateTimestamp() {
        indexedAt = Instant.now();
    }
}
