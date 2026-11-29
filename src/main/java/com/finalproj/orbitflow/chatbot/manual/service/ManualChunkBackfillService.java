package com.finalproj.orbitflow.chatbot.manual.service;

import com.finalproj.orbitflow.chatbot.manual.entity.ManualChunk;
import com.finalproj.orbitflow.chatbot.manual.repository.ManualChunkRepository;
import com.finalproj.orbitflow.chatbot.manual.repository.ManualRepository;
import com.finalproj.orbitflow.global.file.entity.File;
import com.finalproj.orbitflow.global.file.service.FileService;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import dev.langchain4j.store.embedding.EmbeddingSearchRequest;
import dev.langchain4j.store.embedding.EmbeddingStore;
import dev.langchain4j.store.embedding.filter.Filter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.InputStream;
import java.util.*;

import static dev.langchain4j.store.embedding.filter.MetadataFilterBuilder.metadataKey;

/**
 * 기존 매뉴얼의 키워드 검색용 청크 원문(manual_chunk) 백필.
 *
 * <p>manual_chunk 가 생기기 전에 올라간 매뉴얼은 청크 원문이 없다. 저장된 원본 파일을 업로드와 같은 코드
 * ({@link ManualDocumentProcessor})로 다시 분할하고, Chroma 에 저장된 같은 파일의 벡터와
 * index·원문이 모두 같을 때만 저장한다. 하나라도 다르면 저장하지 않고 MISMATCH 로 보고한다.</p>
 *
 * <ul>
 *   <li>이미 청크가 있는 파일은 건너뛴다(여러 번 실행해도 안전).</li>
 *   <li>파일마다 별도 트랜잭션으로 저장한다. 한 파일의 실패가 다른 파일에 영향을 주지 않는다.</li>
 *   <li>Chroma 벡터를 읽으려면 질의 벡터가 필요해 파일마다 임베딩을 1회 호출한다(청크 1개 분량).</li>
 *   <li>dryRun 이면 비교까지만 하고 저장하지 않는다.</li>
 * </ul>
 *
 * @author : rlagkdus
 * @filename : ManualChunkBackfillService
 * @since : 2026. 11. 29.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ManualChunkBackfillService {

    private static final String STATUS_DELETE = "DELETE";

    private final ManualRepository manualRepository;
    private final ManualChunkRepository manualChunkRepository;
    private final FileService fileService;
    private final EmbeddingModel embeddingModel;
    private final EmbeddingStore<TextSegment> embeddingStore;
    private final TransactionTemplate transactionTemplate;

    public enum Status { BACKFILLED, WOULD_BACKFILL, ALREADY_PRESENT, MISMATCH, FAILED }

    public record Item(Long manualId, Long companyId, Long fileId, String fileName,
                       Status status, int chunks, int vectors, String reason) {
    }

    public record Result(boolean dryRun, int total, Map<Status, Long> counts, List<Item> items) {
    }

    record Target(Long manualId, Long companyId, Long categoryId, Long fileId, String fileName, String objectKey) {
    }

    public Result backfill(boolean dryRun) {
        List<Target> targets = transactionTemplate.execute(status ->
                manualRepository.findAllNotDeleted(STATUS_DELETE).stream()
                        .map(m -> new Target(m.getId(), m.getCompany().getId(), m.getCategory().getId(),
                                m.getFile().getId(), m.getFileName(), m.getFilePath()))
                        .toList());

        List<Item> items = new ArrayList<>();
        for (Target t : Objects.requireNonNull(targets)) {
            Item item;
            try {
                item = process(t, dryRun);
            } catch (Exception e) {
                log.error("[MANUAL_CHUNK_BACKFILL_FAILED] manualId={}, companyId={}, fileId={}",
                        t.manualId(), t.companyId(), t.fileId(), e);
                item = new Item(t.manualId(), t.companyId(), t.fileId(), t.fileName(), Status.FAILED, 0, 0,
                        e.getClass().getSimpleName() + ": " + e.getMessage());
            }
            if (item.status() == Status.MISMATCH) {
                log.warn("[MANUAL_CHUNK_BACKFILL_MISMATCH] manualId={}, companyId={}, fileId={}, chunks={}, vectors={}, reason={}",
                        t.manualId(), t.companyId(), t.fileId(), item.chunks(), item.vectors(), item.reason());
            }
            items.add(item);
        }

        Map<Status, Long> counts = new EnumMap<>(Status.class);
        items.forEach(i -> counts.merge(i.status(), 1L, Long::sum));
        log.info("[MANUAL_CHUNK_BACKFILL] dryRun={}, total={}, counts={}", dryRun, items.size(), counts);
        return new Result(dryRun, items.size(), counts, items);
    }

    Item process(Target t, boolean dryRun) throws Exception {
        long existing = manualChunkRepository.countByCompanyIdAndFileId(t.companyId(), t.fileId());
        if (existing > 0) {
            return new Item(t.manualId(), t.companyId(), t.fileId(), t.fileName(), Status.ALREADY_PRESENT,
                    (int) existing, 0, null);
        }

        List<TextSegment> segments;
        File stored = File.builder().id(t.fileId()).objectKey(t.objectKey()).build();
        try (InputStream in = fileService.loadAsResource(stored).getInputStream()) {
            segments = ManualDocumentProcessor.parseAndSplit(in, ManualDocumentProcessor.extractExtension(t.fileName()));
        }

        Map<Integer, String> vectors = new HashMap<>();
        String duplicate = loadVectorTexts(t, segments, vectors);
        String mismatch = duplicate != null ? duplicate : compare(segments, vectors);
        if (mismatch != null) {
            return new Item(t.manualId(), t.companyId(), t.fileId(), t.fileName(), Status.MISMATCH,
                    segments.size(), vectors.size(), mismatch);
        }

        if (dryRun) {
            return new Item(t.manualId(), t.companyId(), t.fileId(), t.fileName(), Status.WOULD_BACKFILL,
                    segments.size(), vectors.size(), null);
        }

        List<ManualChunk> rows = segments.stream()
                .map(s -> ManualChunk.builder()
                        .companyId(t.companyId())
                        .categoryId(t.categoryId())
                        .fileId(t.fileId())
                        .chunkIndex(ManualDocumentProcessor.chunkIndex(s))
                        .content(s.text())
                        .build())
                .toList();
        transactionTemplate.executeWithoutResult(status -> manualChunkRepository.saveAll(rows));
        return new Item(t.manualId(), t.companyId(), t.fileId(), t.fileName(), Status.BACKFILLED,
                rows.size(), vectors.size(), null);
    }

    /** 같은 회사·파일의 Chroma 벡터 원문을 index 별로 읽는다. 같은 index 가 두 번 나오면 그 사유를 돌려준다. */
    private String loadVectorTexts(Target t, List<TextSegment> segments, Map<Integer, String> out) {
        if (segments.isEmpty()) return null;
        Embedding probe = embeddingModel.embed(segments.get(0).text()).content();
        Filter filter = metadataKey("company_id").isEqualTo(t.companyId().toString())
                .and(metadataKey("file_id").isEqualTo(t.fileId().toString()));
        List<EmbeddingMatch<TextSegment>> matches = embeddingStore.search(EmbeddingSearchRequest.builder()
                .queryEmbedding(probe)
                .maxResults(segments.size() + 100) // 벡터가 더 많으면 개수 비교에서 드러나도록 여유를 둔다
                .minScore(0.0)
                .filter(filter)
                .build()).matches();
        for (EmbeddingMatch<TextSegment> m : matches) {
            int idx = ManualDocumentProcessor.chunkIndex(m.embedded());
            if (out.put(idx, m.embedded().text()) != null) {
                return "Chroma 에 index " + idx + " 벡터가 두 개 이상 있습니다";
            }
        }
        return null;
    }

    private static String compare(List<TextSegment> segments, Map<Integer, String> vectors) {
        if (segments.size() != vectors.size()) {
            return "청크 수 " + segments.size() + " ≠ 벡터 수 " + vectors.size();
        }
        for (TextSegment s : segments) {
            int idx = ManualDocumentProcessor.chunkIndex(s);
            String v = vectors.get(idx);
            if (v == null) return "index " + idx + " 벡터가 없습니다";
            if (!v.equals(s.text())) return "index " + idx + " 원문이 벡터 원문과 다릅니다";
        }
        return null;
    }
}
