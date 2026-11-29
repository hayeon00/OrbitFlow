package com.finalproj.orbitflow.chatbot.chatbot.search;

import com.finalproj.orbitflow.chatbot.manual.entity.ManualChunk;
import com.finalproj.orbitflow.chatbot.manual.repository.ManualChunkRepository;
import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * 활성 매뉴얼 청크 원문(manual_chunk)에 대한 BM25 키워드 검색.
 *
 * <p>색인은 (회사 ID, 정렬한 활성 file_id 목록) 단위로 앱 메모리에 캐시한다. 청크는 업로드 후 바뀌지 않으므로
 * 같은 파일 묶음이면 색인도 항상 같다. 매뉴얼 업로드·삭제·활성 전환은 활성 파일 목록을 바꿔 자연히 다른 키가 되므로
 * 별도 무효화가 필요 없고, 앱이 여러 대여도 결과가 어긋나지 않는다.</p>
 *
 * <p>청크 원문이 없는 활성 파일(백필 전)이 있으면 그 파일은 키워드 검색에서 빠지고 벡터 검색으로만 찾는다.
 * 이런 묶음은 백필 후 바로 반영되도록 캐시하지 않는다.</p>
 *
 * @author : rlagkdus
 * @filename : KeywordSearchService
 * @since : 2026. 11. 29.
 */
@Slf4j
@Service
public class KeywordSearchService {

    static final int DEFAULT_CACHE_SIZE = 200;

    private final ManualChunkRepository chunkRepository;
    private final Map<String, Corpus> cache;

    /** 한 회사·활성 파일 묶음의 색인. 만든 뒤 바뀌지 않는다. */
    record Corpus(List<TextSegment> segments, Bm25Index index, boolean complete) {
    }

    @Autowired
    public KeywordSearchService(ManualChunkRepository chunkRepository) {
        this(chunkRepository, DEFAULT_CACHE_SIZE);
    }

    KeywordSearchService(ManualChunkRepository chunkRepository, int cacheSize) {
        this.chunkRepository = chunkRepository;
        this.cache = Collections.synchronizedMap(new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Corpus> eldest) {
                return size() > cacheSize;
            }
        });
    }

    /**
     * 회사의 활성 파일 청크 중 질문과 키워드가 겹치는 상위 k개.
     * 점수는 BM25 점수이며, 메타데이터는 Chroma 청크와 같다(company_id, category_id, file_id, index).
     */
    public List<EmbeddingMatch<TextSegment>> search(Long companyId, Collection<String> activeFileIds, String question, int k) {
        if (companyId == null || activeFileIds == null || activeFileIds.isEmpty() || question == null || question.isBlank()) {
            return List.of();
        }
        List<Long> fileIds = activeFileIds.stream().map(Long::valueOf).distinct().sorted().toList();
        String key = companyId + ":" + fileIds;

        Corpus corpus = cache.get(key);
        if (corpus == null) {
            corpus = load(companyId, fileIds);
            if (corpus.complete()) cache.putIfAbsent(key, corpus);
        }

        List<EmbeddingMatch<TextSegment>> out = new ArrayList<>();
        for (int d : corpus.index().search(question, k)) {
            TextSegment s = corpus.segments().get(d);
            String id = s.metadata().getString("file_id") + ":" + s.metadata().getString("index");
            out.add(new EmbeddingMatch<>(corpus.index().score(question, d), id, null, s));
        }
        return out;
    }

    int cachedCorpora() {
        return cache.size();
    }

    private Corpus load(Long companyId, List<Long> fileIds) {
        List<ManualChunk> rows = chunkRepository.findByCompanyIdAndFileIdInOrderByFileIdAscChunkIndexAsc(companyId, fileIds);
        Set<Long> present = new HashSet<>();
        List<TextSegment> segments = new ArrayList<>(rows.size());
        for (ManualChunk c : rows) {
            // 조회 조건에 회사 ID 가 있지만, 다른 회사 청크가 섞이면 안 되므로 한 번 더 확인한다
            if (!companyId.equals(c.getCompanyId())) continue;
            present.add(c.getFileId());
            Metadata md = new Metadata();
            md.put("company_id", String.valueOf(c.getCompanyId()));
            md.put("category_id", String.valueOf(c.getCategoryId()));
            md.put("file_id", String.valueOf(c.getFileId()));
            md.put("index", String.valueOf(c.getChunkIndex()));
            segments.add(TextSegment.from(c.getContent(), md));
        }
        List<Long> missing = fileIds.stream().filter(f -> !present.contains(f)).toList();
        if (!missing.isEmpty()) {
            log.warn("[RAG_KEYWORD_MISSING_CHUNKS] companyId={}, fileIds={} (벡터 검색으로만 찾음, 백필 필요)", companyId, missing);
        }
        Bm25Index index = new Bm25Index(segments.stream().map(TextSegment::text).toList());
        return new Corpus(segments, index, missing.isEmpty());
    }
}
