package com.finalproj.orbitflow.chatbot.chatbot.search;

import com.finalproj.orbitflow.chatbot.manual.entity.ManualChunk;
import com.finalproj.orbitflow.chatbot.manual.repository.ManualChunkRepository;
import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 검색 방식 스위치와 RRF 결합, 키워드 검색 실패 시 벡터 유지 확인 */
class HybridRetrievalTest {

    private static final Long COMPANY = 1L;

    private static TextSegment seg(String fileId, int index, String text) {
        return TextSegment.from(text, Metadata.from(Map.of(
                "company_id", "1", "category_id", "4", "file_id", fileId, "index", String.valueOf(index))));
    }

    private static EmbeddingMatch<TextSegment> vec(double score, TextSegment s) {
        return new EmbeddingMatch<>(score, "v-" + s.text().hashCode(), null, s);
    }

    private static ManualChunk row(long fileId, int index, String text) {
        return ManualChunk.builder().companyId(COMPANY).categoryId(4L).fileId(fileId).chunkIndex(index).content(text).build();
    }

    @Test
    void vector_모드는_벡터_결과를_그대로_돌려준다() {
        List<EmbeddingMatch<TextSegment>> v = List.of(vec(0.9, seg("10", 0, "a")), vec(0.8, seg("10", 1, "b")));

        HybridRetrieval.Outcome out = HybridRetrieval.vectorOnly().apply(COMPANY, List.of("10"), "질문", v, 50);

        assertThat(out.matches()).isSameAs(v);
        assertThat(out.mode()).isEqualTo(HybridRetrieval.Mode.VECTOR);
        assertThat(out.keywordHits()).isZero();
    }

    @Test
    void hybrid_모드는_벡터가_놓친_키워드_청크를_RRF로_끌어올린다() {
        ManualChunkRepository repo = mock(ManualChunkRepository.class);
        when(repo.findByCompanyIdAndFileIdInOrderByFileIdAscChunkIndexAsc(eq(COMPANY), anyCollection())).thenReturn(List.of(
                row(10, 0, "연차 차감 순서는 사용 기한이 빠른 연차부터입니다."),
                row(10, 1, "| 반반차 | 차감 | 0.25일 |"),
                row(10, 2, "결재선 규칙은 회사 설정입니다.")));
        HybridRetrieval hybrid = new HybridRetrieval(HybridRetrieval.Mode.HYBRID, new KeywordSearchService(repo));
        // 벡터는 0번과 2번만 찾았고 표 행(1번)은 놓친 상황
        List<EmbeddingMatch<TextSegment>> v = List.of(
                vec(0.81, seg("10", 0, "연차 차감 순서는 사용 기한이 빠른 연차부터입니다.")),
                vec(0.80, seg("10", 2, "결재선 규칙은 회사 설정입니다.")));

        HybridRetrieval.Outcome out = hybrid.apply(COMPANY, List.of("10"), "반반차 쓰면 연차 얼마나 차감돼요?", v, 50);

        assertThat(out.matches()).extracting(m -> HybridRetrieval.key(m.embedded())).contains("10:1");
        assertThat(out.keywordKeys()).contains("10:1");
        assertThat(out.vectorKeys()).doesNotContain("10:1");
        // 벡터 결과는 Chroma 원본 객체가 유지된다
        assertThat(out.matches()).filteredOn(m -> HybridRetrieval.key(m.embedded()).equals("10:0"))
                .singleElement().extracting(EmbeddingMatch::embeddingId).asString().startsWith("v-");
        // 상위 2개 선택 기준: 1번(표 행)은 키워드 상위 2개에만, 0번은 양쪽 상위 2개에 든다
        assertThat(out.matches().subList(0, 2)).extracting(m -> HybridRetrieval.key(m.embedded())).containsExactlyInAnyOrder("10:0", "10:1");
        assertThat(out.sourceSummary(out.matches().subList(0, 2))).isEqualTo("vectorOnly=0,keywordOnly=1,both=1,neither=0");
    }

    @Test
    void 키워드_검색이_실패하면_벡터_결과로_계속_진행한다() {
        ManualChunkRepository repo = mock(ManualChunkRepository.class);
        when(repo.findByCompanyIdAndFileIdInOrderByFileIdAscChunkIndexAsc(any(), anyCollection()))
                .thenThrow(new RuntimeException("db down"));
        HybridRetrieval hybrid = new HybridRetrieval(HybridRetrieval.Mode.HYBRID, new KeywordSearchService(repo));
        List<EmbeddingMatch<TextSegment>> v = List.of(vec(0.9, seg("10", 0, "a")));

        HybridRetrieval.Outcome out = hybrid.apply(COMPANY, List.of("10"), "질문", v, 50);

        assertThat(out.fallback()).isTrue();
        assertThat(out.matches()).isSameAs(v);
    }

    @Test
    void 설정값은_vector_hybrid만_허용한다() {
        assertThat(HybridRetrieval.parse(null)).isEqualTo(HybridRetrieval.Mode.VECTOR);
        assertThat(HybridRetrieval.parse(" HYBRID ")).isEqualTo(HybridRetrieval.Mode.HYBRID);
        assertThatThrownBy(() -> HybridRetrieval.parse("bm25")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new HybridRetrieval(HybridRetrieval.Mode.HYBRID, null)).isInstanceOf(IllegalArgumentException.class);
    }
}
