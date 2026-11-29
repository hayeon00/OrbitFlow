package com.finalproj.orbitflow.chatbot.chatbot.search;

import org.assertj.core.data.Offset;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 키워드 검색 부품(토큰화·BM25·RRF) 동작 확인. 값은 05-hybrid-search-plan.md 에서 평가 전에 고정한 것과 같아야 한다.
 */
class KeywordSearchComponentsTest {

    @Test
    void 문자_2gram으로_나눈다() {
        assertThat(KoreanBigramTokenizer.tokens("오전반차는 0.5일!")).containsExactly("오전", "전반", "반차", "차는", "0.", ".5", "5일");
        assertThat(KoreanBigramTokenizer.tokens("A | 휴")).containsExactly("a", "휴");
        assertThat(KoreanBigramTokenizer.tokens(null)).isEmpty();
    }

    @Test
    void 평가에서_고정한_설계값을_쓴다() {
        assertThat(Bm25Index.K1).isEqualTo(1.2);
        assertThat(Bm25Index.B).isEqualTo(0.75);
        assertThat(RrfFusion.K).isEqualTo(60);
    }

    @Test
    void BM25는_질문_단어가_많이_겹치는_문서를_먼저_준다() {
        Bm25Index idx = new Bm25Index(List.of(
                "| 오전반차 | 차감 | 0.5일 |",
                "반차 시간 정책: 오전반차 후 출근시간을 정합니다.",
                "결재 양식은 임시 저장 상태에서만 삭제할 수 있습니다."));
        assertThat(idx.search("오전반차 차감 일수", 3).get(0)).isEqualTo(0);
        assertThat(idx.search("오전반차 차감 일수", 3, d -> d != 0)).doesNotContain(0, 2);
        assertThat(idx.search("전혀 관계없는 말", 3)).isEmpty();
    }

    @Test
    void RRF는_두_목록_순위의_역수를_더하고_동점이면_첫_목록_순서를_따른다() {
        List<Map.Entry<String, Double>> r = RrfFusion.fuse(List.of(List.of("a", "b"), List.of("b", "c")));
        assertThat(r.get(0).getKey()).isEqualTo("b");
        assertThat(r.get(0).getValue()).isCloseTo(1.0 / 62 + 1.0 / 61, Offset.offset(1e-12));
        assertThat(r.stream().map(Map.Entry::getKey)).containsExactly("b", "a", "c");

        List<Map.Entry<String, Double>> tie = RrfFusion.fuse(List.of(List.of("x", "y"), List.of("y", "x")));
        assertThat(tie.stream().map(Map.Entry::getKey)).containsExactly("x", "y");
    }
}
