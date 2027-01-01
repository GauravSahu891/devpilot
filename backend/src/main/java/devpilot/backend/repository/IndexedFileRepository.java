package devpilot.backend.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import devpilot.backend.entity.IndexedFile;

public interface IndexedFileRepository extends JpaRepository<IndexedFile, UUID> {

    Optional<IndexedFile> findByRepositoryIdAndFilePath(
            UUID repositoryId,
            String filePath
    );

    List<IndexedFile> findAllByRepositoryId(UUID repositoryId);

    void deleteByRepositoryIdAndFilePath(
            UUID repositoryId,
            String filePath
    );

    void deleteAllByRepositoryId(UUID repositoryId);
}
