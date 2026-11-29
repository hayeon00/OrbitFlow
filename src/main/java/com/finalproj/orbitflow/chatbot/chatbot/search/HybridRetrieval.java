package com.finalproj.orbitflow.chatbot.chatbot.search;

import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * 검색 방식 스위치. {@code chatbot.retrieval.mode} 가 vector 이면 벡터 결과를 그대로 쓰고,
 * hybrid 이면 벡터 상위 50개와 BM25 상위 50개를 RRF(k=60)로 합친다.
 *
 * <p>키워드 검색에서 오류가 나면 경고 로그를 남기고 벡터 결과만으로 계속 답한다.
 * 설계: docs/rag-chunking-eval/06-hybrid-search-production-design.md</p>
 *
 * @author : rlagkdus
 * @filename : HybridRetrieval
 * @since : 2026. 11. 29.
 */
@Slf4j
@Component
public class HybridRetrieval {

    public enum Mode { VECTOR, HYBRID }

    /** 결합 결과와 로그용 정보. vectorKeys/keywordKeys 는 각 검색 결과의 청크 키(file_id:index)를 순위 순서로 담는다. */
    public record Outcome(List<EmbeddingMatch<TextSegment>> matches, Mode mode, long keywordMs, int keywordHits,
                          boolean fallback, List<String> vectorKeys, List<String> keywordKeys) {

        /**
         * 선택된 n개 청크가 벡터 상위 n개 / 키워드 상위 n개 중 어디에 들었는지 센다.
         * keywordOnly 는 벡터만으로는 뽑히지 않았을 청크(하이브리드 덕분에 들어온 청크)다.
         */
        public String sourceSummary(List<EmbeddingMatch<TextSegment>> selected) {
            int n = selected.size();
            Set<String> vTop = new HashSet<>(vectorKeys.subList(0, Math.min(n, vectorKeys.size())));
            Set<String> kTop = new HashSet<>(keywordKeys.subList(0, Math.min(n, keywordKeys.size())));
            int v = 0, kw = 0, both = 0, neither = 0;
            for (EmbeddingMatch<TextSegment> m : selected) {
                String key = key(m.embedded());
                boolean inV = vTop.contains(key), inK = kTop.contains(key);
                if (inV && inK) both++;
                else if (inV) v++;
                else if (inK) kw++;
                else neither++;
            }
            return "vectorOnly=" + v + ",keywordOnly=" + kw + ",both=" + both + ",neither=" + neither;
        }
    }

    private final Mode mode;
    private final KeywordSearchService keywordSearch;

    @Autowired
    public HybridRetrieval(@Value("${chatbot.retrieval.mode:vector}") String mode, KeywordSearchService keywordSearch) {
        this(parse(mode), keywordSearch);
    }

    public HybridRetrieval(Mode mode, KeywordSearchService keywordSearch) {
        this.mode = mode;
        this.keywordSearch = keywordSearch;
        if (mode == Mode.HYBRID && keywordSearch == null) {
            throw new IllegalArgumentException("hybrid 모드에는 KeywordSearchService 가 필요합니다.");
        }
        log.info("[RAG_RETRIEVAL_MODE] mode={}", mode);
    }

    /** 기존 동작(벡터만). 테스트나 키워드 검색이 없는 구성에서 쓴다. */
    public static HybridRetrieval vectorOnly() {
        return new HybridRetrieval(Mode.VECTOR, null);
    }

    public Mode mode() {
        return mode;
    }

    /**
     * @param activeFileIds 이 질문에서 검색이 허용된 활성 파일(회사·카테고리로 이미 거른 목록)
     * @param vector        활성 파일로 거른 벡터 검색 결과(점수 순)
     */
    public Outcome apply(Long companyId, Collection<String> activeFileIds, String question,
                         List<EmbeddingMatch<TextSegment>> vector, int k) {
        List<String> vKeys = vector.stream().map(m -> key(m.embedded())).toList();
        if (mode == Mode.VECTOR) {
            return new Outcome(vector, mode, 0, 0, false, vKeys, List.of());
        }

        long t0 = System.nanoTime();
        List<EmbeddingMatch<TextSegment>> keyword;
        try {
            keyword = keywordSearch.search(companyId, activeFileIds, question, k);
        } catch (RuntimeException e) {
            log.warn("[RAG_KEYWORD_SEARCH_FAILED] companyId={} (벡터 결과로 계속 진행)", companyId, e);
            return new Outcome(vector, mode, (System.nanoTime() - t0) / 1_000_000, 0, true, vKeys, List.of());
        }
        long keywordMs = (System.nanoTime() - t0) / 1_000_000;

        Map<String, EmbeddingMatch<TextSegment>> byKey = new HashMap<>();
        List<String> vList = new ArrayList<>(), kList = new ArrayList<>();
        for (EmbeddingMatch<TextSegment> m : vector) {
            String key = key(m.embedded());
            vList.add(key);
            byKey.putIfAbsent(key, m);
        }
        for (EmbeddingMatch<TextSegment> m : keyword) {
            String key = key(m.embedded());
            kList.add(key);
            byKey.putIfAbsent(key, m); // 같은 청크면 벡터 쪽(Chroma 원본)을 쓴다
        }

        List<EmbeddingMatch<TextSegment>> fused = new ArrayList<>();
        for (Map.Entry<String, Double> e : RrfFusion.fuse(List.of(vList, kList))) {
            if (fused.size() >= k) break;
            EmbeddingMatch<TextSegment> m = byKey.get(e.getKey());
            fused.add(new EmbeddingMatch<>(e.getValue(), m.embeddingId(), m.embedding(), m.embedded()));
        }
        return new Outcome(fused, mode, keywordMs, keyword.size(), false, vKeys, kList);
    }

    static String key(TextSegment s) {
        Object f = s.metadata().toMap().get("file_id");
        Object i = s.metadata().toMap().get("index");
        return f + ":" + i;
    }

    static Mode parse(String value) {
        if (value == null || value.isBlank()) return Mode.VECTOR;
        return switch (value.trim().toLowerCase(Locale.ROOT)) {
            case "vector" -> Mode.VECTOR;
            case "hybrid" -> Mode.HYBRID;
            default -> throw new IllegalArgumentException("chatbot.retrieval.mode 는 vector 또는 hybrid 여야 합니다: " + value);
        };
    }
}
