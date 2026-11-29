package com.finalproj.orbitflow.chatbot.eval.chunking;

import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import dev.langchain4j.store.embedding.EmbeddingSearchRequest;
import dev.langchain4j.store.embedding.inmemory.InMemoryEmbeddingStore;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static dev.langchain4j.store.embedding.filter.MetadataFilterBuilder.metadataKey;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * 평가용 하이브리드 저장소 래퍼 동작 확인 (API 호출 없음, 기본 빌드에서 실행).
 * 토큰화·BM25·RRF 자체는 운영 테스트 KeywordSearchComponentsTest 에서 확인한다.
 */
class HybridSearchTest {

    @Test
    void 저장소_래퍼는_첫_검색만_하이브리드로_바꾸고_필터를_지킨다() {
        InMemoryEmbeddingStore<TextSegment> mem = new InMemoryEmbeddingStore<>();
        String[] question = {"차감 일수"}; // BM25 로는 1번만 걸린다
        HybridSearch.HybridSearchStore store = new HybridSearch.HybridSearchStore(mem, () -> question[0]);
        List<TextSegment> segs = List.of(seg("반차 시간 정책", 0, "1"), seg("| 오전반차 | 차감 | 0.5일 |", 1, "1"),
                seg("| 오전반차 | 차감 | 0.5일 |", 0, "2"));
        // 벡터상으로는 0번이 질문과 가장 가깝게 둔다
        Embedding q = Embedding.from(new float[]{1, 0});
        store.addAll(List.of(Embedding.from(new float[]{1, 0}), Embedding.from(new float[]{0.6f, 0.8f}),
                Embedding.from(new float[]{0.6f, 0.8f})), segs);

        EmbeddingSearchRequest first = EmbeddingSearchRequest.builder().queryEmbedding(q).maxResults(50).minScore(0.0)
                .filter(metadataKey("file_id").isEqualTo("1")).build();
        List<EmbeddingMatch<TextSegment>> m = store.search(first).matches();
        assertThat(m).extracting(x -> HybridSearch.HybridSearchStore.key(x.embedded())).containsExactly("1:1", "1:0");

        // 같은 질문의 두 번째 검색(앞뒤 청크 조회)은 벡터 저장소 결과 그대로
        List<EmbeddingMatch<TextSegment>> second = store.search(first).matches();
        assertThat(second.get(0).embedded().text()).isEqualTo("반차 시간 정책");
    }

    private static TextSegment seg(String text, int index, String fileId) {
        Metadata md = new Metadata();
        md.put("index", String.valueOf(index));
        md.put("file_id", fileId);
        return TextSegment.from(text, md);
    }
}
