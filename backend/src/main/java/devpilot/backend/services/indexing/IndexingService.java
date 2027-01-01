package devpilot.backend.services.indexing;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import devpilot.backend.entity.IndexStatus;
import devpilot.backend.entity.IndexedFile;
import devpilot.backend.entity.Repository;
import devpilot.backend.exceptions.BadRequestException;
import devpilot.backend.exceptions.NotFoundException;
import devpilot.backend.repository.IndexedFileRepository;
import devpilot.backend.repository.RepositoryRepository;
import devpilot.backend.services.UserService;
import devpilot.backend.services.ai.RagSettings;
import devpilot.backend.services.github.GithubApiClient;
import devpilot.backend.services.github.GithubRateLimiter;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@RequiredArgsConstructor
@Slf4j
public class IndexingService {

    private static final int PROGRESS_EVERY_N_FILES = 5;

    private final RepositoryRepository repositoryRepository;
    private final IndexedFileRepository indexedFileRepository;
    private final UserService userService;
    private final GithubApiClient gitHubApiClient;
    private final CodeFileFilter fileFilter;
    private final CodeChunker codeChunker;
    private final GithubRateLimiter rateLimiter;
    private final VectorStore vectorStore;

    @Value("${app.indexing.max-file-bytes:102400}")
    private long maxFileBytes;

    public Repository startIndexing(UUID repoId, UUID userId) {

        Repository repo = repositoryRepository.findByIdAndUserId(repoId, userId)
                .orElseThrow(() -> new NotFoundException("Repository not found"));

        if (repo.getIndexStatus() == IndexStatus.INDEXING) {
            throw new BadRequestException("Repository is already being indexed");
        }

        repo.setIndexStatus(IndexStatus.INDEXING);
        repo.setFilesProcessed(0);
        repo.setFilesTotal(0);
        repo.setErrorMessage(null);
        repo.setUpdatedAt(Instant.now());

        return repositoryRepository.save(repo);
    }

    @Async("indexingExecutor")
    public void indexAsync(UUID repoId, UUID userId) {
        try {
            doIndex(repoId, userId);
        } catch (Exception ex) {
            log.error("Indexing failed for repository {}", repoId, ex);
            markFailed(repoId, ex.getMessage());
        }
    }

    private void doIndex(UUID repoId, UUID userId) {

        Repository repo = repositoryRepository.findById(repoId)
                .orElseThrow(() -> new NotFoundException("Repository not found"));

        String token = userService.decryptAccessToken(
                userService.requiredById(userId)
        );

        Map<String, Object> tree = gitHubApiClient.getRepoTree(
                token,
                repo.getOwner(),
                repo.getName(),
                repo.getDefaultBranch()
        );

        if (tree == null || Boolean.TRUE.equals(tree.get("truncated"))) {
            throw new IllegalStateException(
                    "GitHub repository tree is missing or truncated. Indexing stopped to protect existing data."
            );
        }

        List<Map<String, Object>> files = listIndexableFiles(tree);

        List<IndexedFile> previouslyIndexed =
                indexedFileRepository.findAllByRepositoryId(repoId);

        Map<String, IndexedFile> previousFiles = new HashMap<>();

        for (IndexedFile file : previouslyIndexed) {
            previousFiles.put(file.getFilePath(), file);
        }

        // First indexing: remove any old vectors that have no SHA records.
        if (previouslyIndexed.isEmpty()) {
            deleteRepositoryVectors(repoId.toString());
        }

        Set<String> currentPaths = new HashSet<>();

        int processed = 0;
        int totalChunks = 0;
        int totalFiles = files.size();

        updateProgress(
                repoId,
                totalFiles,
                0,
                0,
                IndexStatus.INDEXING,
                null
        );

        for (Map<String, Object> entry : files) {

            String path = String.valueOf(entry.get("path"));
            String sha = String.valueOf(entry.get("sha"));

            if (sha == null || sha.isBlank() || "null".equals(sha)) {
                throw new IllegalStateException(
                        "GitHub did not return a valid SHA for " + path
                );
            }

            currentPaths.add(path);

            IndexedFile previous = previousFiles.get(path);

            // Skip unchanged files.
            if (previous != null && sha.equals(previous.getFileSha())) {

                totalChunks += previous.getChunkCount();

                log.info("Skipping unchanged file: {}", path);

            } else {

                // Fetch and prepare new content before deleting old vectors.
                String content = gitHubApiClient.getFileContentBySha(
                        token,
                        repo.getOwner(),
                        repo.getName(),
                        sha
                );

                if (content == null) {
                    throw new IllegalStateException(
                            "Could not fetch content for file: " + path
                    );
                }

                List<Document> chunks = codeChunker.chunkFile(
                        repoId.toString(),
                        path,
                        content
                );

                // Remove only this file's old vectors.
                deleteFileVectors(repoId.toString(), path);

                // Add new vectors.
                if (!chunks.isEmpty()) {
                    vectorStore.add(chunks);
                }

                // Save the new SHA only after vector insertion succeeds.
                IndexedFile indexedFile = previous != null
                        ? previous
                        : new IndexedFile();

                indexedFile.setRepositoryId(repoId);
                indexedFile.setFilePath(path);
                indexedFile.setFileSha(sha);
                indexedFile.setChunkCount(chunks.size());

                indexedFileRepository.save(indexedFile);

                totalChunks += chunks.size();

                log.info(
                        "Indexed file: {} ({} chunks)",
                        path,
                        chunks.size()
                );
            }

            processed++;

            if (processed % PROGRESS_EVERY_N_FILES == 0
                    || processed == totalFiles) {

                updateProgress(
                        repoId,
                        totalFiles,
                        processed,
                        totalChunks,
                        IndexStatus.INDEXING,
                        null
                );
            }

            rateLimiter.pause();
        }

        // Remove files that no longer exist in the GitHub tree.
        for (IndexedFile oldFile : previouslyIndexed) {

            if (!currentPaths.contains(oldFile.getFilePath())) {

                deleteFileVectors(
                        repoId.toString(),
                        oldFile.getFilePath()
                );

                indexedFileRepository.delete(oldFile);

                log.info(
                        "Removed deleted file from index: {}",
                        oldFile.getFilePath()
                );
            }
        }

        markReady(
                repoId,
                totalFiles,
                processed,
                totalChunks,
                repo.getFullName()
        );
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> listIndexableFiles(
            Map<String, Object> tree
    ) {

        if (tree == null || tree.get("tree") == null) {
            throw new IllegalStateException(
                    "GitHub repository tree response is invalid."
            );
        }

        List<Map<String, Object>> entries =
                (List<Map<String, Object>>) tree.get("tree");

        return entries.stream()
                .filter(entry ->
                        "blob".equals(String.valueOf(entry.get("type")))
                )
                .filter(entry -> {
                    String path = String.valueOf(entry.get("path"));

                    long size = entry.get("size") instanceof Number number
                            ? number.longValue()
                            : 0L;

                    return fileFilter.isEligible(
                            path,
                            size,
                            maxFileBytes
                    );
                })
                .toList();
    }

    private void deleteRepositoryVectors(String repoId) {

        var filter = new FilterExpressionBuilder()
                .eq(RagSettings.METADATA_REPO_ID, repoId)
                .build();

        vectorStore.delete(filter);
    }

    private void deleteFileVectors(String repoId, String filePath) {

        FilterExpressionBuilder builder = new FilterExpressionBuilder();

        var filter = builder.and(
                builder.eq(RagSettings.METADATA_REPO_ID, repoId),
                builder.eq("filePath", filePath)
        ).build();

        vectorStore.delete(filter);
    }

    @Transactional
    protected void updateProgress(
            UUID repoId,
            int total,
            int processed,
            int chunks,
            IndexStatus status,
            String error
    ) {

        repositoryRepository.findById(repoId).ifPresent(repo -> {

            repo.setFilesTotal(total);
            repo.setFilesProcessed(processed);
            repo.setChunkCount(chunks);
            repo.setIndexStatus(status);
            repo.setErrorMessage(error);
            repo.setUpdatedAt(Instant.now());

            repositoryRepository.save(repo);
        });
    }

    @Transactional
    protected void markReady(
            UUID repoId,
            int totalFiles,
            int processedFiles,
            int totalChunks,
            String fullName
    ) {

        repositoryRepository.findById(repoId).ifPresent(repo -> {

            repo.setIndexStatus(IndexStatus.READY);
            repo.setFilesTotal(totalFiles);
            repo.setFilesProcessed(processedFiles);
            repo.setChunkCount(totalChunks);
            repo.setIndexedAt(Instant.now());
            repo.setErrorMessage(null);
            repo.setUpdatedAt(Instant.now());

            repositoryRepository.save(repo);
        });

        log.info(
                "Indexed {} files ({} chunks) for {}",
                processedFiles,
                totalChunks,
                fullName
        );
    }

    @Transactional
    protected void markFailed(UUID repoId, String message) {

        repositoryRepository.findById(repoId).ifPresent(repo -> {

            repo.setIndexStatus(IndexStatus.FAILED);

            repo.setErrorMessage(
                    message != null && message.length() > 2000
                            ? message.substring(0, 2000)
                            : message
            );

            repo.setUpdatedAt(Instant.now());

            repositoryRepository.save(repo);
        });
    }
}
