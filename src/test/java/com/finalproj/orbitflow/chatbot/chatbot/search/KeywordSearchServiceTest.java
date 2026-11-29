package com.finalproj.orbitflow.chatbot.chatbot.search;

import com.finalproj.orbitflow.chatbot.manual.entity.ManualChunk;
import com.finalproj.orbitflow.chatbot.manual.repository.ManualChunkRepository;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 키워드 검색: 회사 분리, 캐시 키(회사 + 활성 파일 목록), 백필 전 파일 처리 */
class KeywordSearchServiceTest {

    private static ManualChunk row(long companyId, long fileId, int index, String text) {
        return ManualChunk.builder().companyId(companyId).categoryId(4L).fileId(fileId).chunkIndex(index).content(text).build();
    }

    @Test
    void 결과_메타데이터는_Chroma_청크와_같은_형식이다() {
        ManualChunkRepository repo = mock(ManualChunkRepository.class);
        when(repo.findByCompanyIdAndFileIdInOrderByFileIdAscChunkIndexAsc(1L, List.of(10L)))
                .thenReturn(List.of(row(1, 10, 3, "| 오전반차 | 차감 | 0.5일 |")));

        List<EmbeddingMatch<TextSegment>> r = new KeywordSearchService(repo).search(1L, List.of("10"), "오전반차 차감", 50);

        assertThat(r).singleElement().satisfies(m -> {
            assertThat(m.embedded().metadata().toMap()).containsEntry("company_id", "1").containsEntry("category_id", "4")
                    .containsEntry("file_id", "10").containsEntry("index", "3");
            assertThat(m.embeddingId()).isEqualTo("10:3");
            assertThat(m.score()).isPositive();
        });
    }

    @Test
    void 다른_회사의_청크가_섞여_와도_결과에_넣지_않는다() {
        ManualChunkRepository repo = mock(ManualChunkRepository.class);
        when(repo.findByCompanyIdAndFileIdInOrderByFileIdAscChunkIndexAsc(eq(1L), anyCollection()))
                .thenReturn(List.of(row(1, 10, 0, "우리 회사 오전반차 규정"), row(2, 10, 1, "다른 회사 오전반차 규정")));

        List<EmbeddingMatch<TextSegment>> r = new KeywordSearchService(repo).search(1L, List.of("10"), "오전반차 규정", 50);

        assertThat(r).extracting(m -> m.embedded().text()).containsExactly("우리 회사 오전반차 규정");
    }

    @Test
    void 같은_회사_같은_활성_파일_묶음이면_DB를_다시_읽지_않는다() {
        ManualChunkRepository repo = mock(ManualChunkRepository.class);
        when(repo.findByCompanyIdAndFileIdInOrderByFileIdAscChunkIndexAsc(eq(1L), anyCollection()))
                .thenReturn(List.of(row(1, 10, 0, "연차 차감"), row(1, 11, 0, "반차 시간")));
        KeywordSearchService svc = new KeywordSearchService(repo);

        svc.search(1L, List.of("10", "11"), "연차", 50);
        svc.search(1L, List.of("11", "10"), "반차", 50); // 순서만 다른 같은 묶음
        verify(repo, times(1)).findByCompanyIdAndFileIdInOrderByFileIdAscChunkIndexAsc(eq(1L), anyCollection());

        svc.search(1L, List.of("10"), "연차", 50);       // 파일 하나가 비활성화된 경우 = 다른 묶음
        svc.search(2L, List.of("10", "11"), "연차", 50); // 다른 회사 = 다른 묶음
        verify(repo, times(3)).findByCompanyIdAndFileIdInOrderByFileIdAscChunkIndexAsc(anyLong(), anyCollection());
        assertThat(svc.cachedCorpora()).isEqualTo(2); // 회사 2는 청크가 없어(백필 전) 캐시하지 않음
    }

    @Test
    void 청크가_없는_활성_파일이_있으면_캐시하지_않아_백필_후_바로_반영된다() {
        ManualChunkRepository repo = mock(ManualChunkRepository.class);
        when(repo.findByCompanyIdAndFileIdInOrderByFileIdAscChunkIndexAsc(eq(1L), anyCollection()))
                .thenReturn(List.of(row(1, 10, 0, "연차 차감")))                                  // 11번 파일은 백필 전
                .thenReturn(List.of(row(1, 10, 0, "연차 차감"), row(1, 11, 0, "반반차 0.25일 차감"))); // 백필 후
        KeywordSearchService svc = new KeywordSearchService(repo);

        assertThat(svc.search(1L, List.of("10", "11"), "반반차", 50)).isEmpty();
        assertThat(svc.cachedCorpora()).isZero();
        assertThat(svc.search(1L, List.of("10", "11"), "반반차", 50)).extracting(m -> m.embedded().text())
                .containsExactly("반반차 0.25일 차감");
        assertThat(svc.cachedCorpora()).isEqualTo(1);
    }

    @Test
    void 빈_입력이면_DB를_읽지_않는다() {
        ManualChunkRepository repo = mock(ManualChunkRepository.class);
        KeywordSearchService svc = new KeywordSearchService(repo);

        assertThat(svc.search(1L, List.of(), "질문", 50)).isEmpty();
        assertThat(svc.search(1L, List.of("10"), " ", 50)).isEmpty();
        verifyNoInteractions(repo);
    }

    @Test
    void 캐시는_상한을_넘으면_오래된_것부터_비운다() {
        ManualChunkRepository repo = mock(ManualChunkRepository.class);
        when(repo.findByCompanyIdAndFileIdInOrderByFileIdAscChunkIndexAsc(anyLong(), anyCollection())).thenAnswer(inv -> {
            long company = inv.getArgument(0);
            return List.of(row(company, 10, 0, "연차"));
        });
        KeywordSearchService svc = new KeywordSearchService(repo, 2);

        svc.search(1L, List.of("10"), "연차", 50);
        svc.search(2L, List.of("10"), "연차", 50);
        svc.search(3L, List.of("10"), "연차", 50);

        assertThat(svc.cachedCorpora()).isEqualTo(2);
    }
}
