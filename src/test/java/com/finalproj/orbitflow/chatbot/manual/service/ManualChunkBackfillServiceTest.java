package com.finalproj.orbitflow.chatbot.manual.service;

import com.finalproj.orbitflow.chatbot.manual.entity.ManualChunk;
import com.finalproj.orbitflow.chatbot.manual.entity.ManualMetadata;
import com.finalproj.orbitflow.chatbot.manual.repository.ManualChunkRepository;
import com.finalproj.orbitflow.chatbot.manual.repository.ManualRepository;
import com.finalproj.orbitflow.chatbot.manual.service.ManualChunkBackfillService.Result;
import com.finalproj.orbitflow.chatbot.manual.service.ManualChunkBackfillService.Status;
import com.finalproj.orbitflow.chatbot.manualcategory.entity.ManualCategory;
import com.finalproj.orbitflow.global.file.entity.File;
import com.finalproj.orbitflow.global.file.service.FileService;
import com.finalproj.orbitflow.hr.company.entity.Company;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import dev.langchain4j.store.embedding.inmemory.InMemoryEmbeddingStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 기존 매뉴얼 청크 원문 백필: Chroma 벡터와 index·원문이 모두 같을 때만 저장한다. */
class ManualChunkBackfillServiceTest {

    private static final Long COMPANY = 1L;
    private static final Long CATEGORY = 3L;
    private static final String TEXT = String.join("\n\n",
            Collections.nCopies(12, "연차는 사용 기한이 빠른 순서로 차감됩니다. 결재가 최종 승인되면 차감됩니다."));

    private ManualRepository manualRepository;
    private ManualChunkRepository chunkRepository;
    private FileService fileService;
    private InMemoryEmbeddingStore<TextSegment> store;
    private ManualChunkBackfillService service;
    private Company company;
    private ManualCategory category;

    @BeforeEach
    void setUp() {
        manualRepository = mock(ManualRepository.class);
        chunkRepository = mock(ManualChunkRepository.class);
        fileService = mock(FileService.class);
        store = new InMemoryEmbeddingStore<>();
        EmbeddingModel embedding = mock(EmbeddingModel.class);
        when(embedding.embed(anyString())).thenReturn(Response.from(Embedding.from(new float[]{1f, 0f})));
        TransactionTemplate tx = new TransactionTemplate(mock(PlatformTransactionManager.class));
        service = new ManualChunkBackfillService(manualRepository, chunkRepository, fileService, embedding, store, tx);

        company = mock(Company.class);
        when(company.getId()).thenReturn(COMPANY);
        category = mock(ManualCategory.class);
        when(category.getId()).thenReturn(CATEGORY);
    }

    private ManualMetadata manual(long id, long fileId, String fileName) {
        return ManualMetadata.builder().id(id).company(company).category(category)
                .file(File.builder().id(fileId).objectKey("chat/" + fileId).build())
                .fileName(fileName).filePath("chat/" + fileId).status("SUCCESS").isActive(true).build();
    }

    /** 업로드 때와 같은 방식으로 원본 파일과 Chroma 벡터를 준비한다. */
    private List<TextSegment> uploaded(long fileId, String text, boolean storeVectors) throws Exception {
        when(fileService.loadAsResource(argThat(f -> f != null && ("chat/" + fileId).equals(f.getObjectKey()))))
                .thenReturn(new ByteArrayResource(text.getBytes(StandardCharsets.UTF_8)));
        List<TextSegment> segs = ManualDocumentProcessor.parseAndSplit(
                new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)), ".txt");
        segs.forEach(s -> {
            s.metadata().add("company_id", COMPANY.toString());
            s.metadata().add("category_id", CATEGORY.toString());
            s.metadata().add("file_id", String.valueOf(fileId));
        });
        if (storeVectors) {
            List<Embedding> vectors = new ArrayList<>();
            segs.forEach(s -> vectors.add(Embedding.from(new float[]{1f, 0f})));
            store.addAll(vectors, segs);
        }
        return segs;
    }

    @Test
    void 벡터와_원문이_같으면_업로드와_같은_청크를_저장한다() throws Exception {
        List<TextSegment> segs = uploaded(77L, TEXT, true);
        when(manualRepository.findAllNotDeleted("DELETE")).thenReturn(List.of(manual(5L, 77L, "m.txt")));

        Result r = service.backfill(false);

        assertThat(r.items()).singleElement().satisfies(i -> {
            assertThat(i.status()).isEqualTo(Status.BACKFILLED);
            assertThat(i.chunks()).isEqualTo(segs.size()).isGreaterThan(1);
            assertThat(i.vectors()).isEqualTo(segs.size());
        });
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<ManualChunk>> saved = ArgumentCaptor.forClass(List.class);
        verify(chunkRepository).saveAll(saved.capture());
        assertThat(saved.getValue()).extracting(ManualChunk::getContent).containsExactlyElementsOf(segs.stream().map(TextSegment::text).toList());
        assertThat(saved.getValue()).allSatisfy(c -> {
            assertThat(c.getCompanyId()).isEqualTo(COMPANY);
            assertThat(c.getCategoryId()).isEqualTo(CATEGORY);
            assertThat(c.getFileId()).isEqualTo(77L);
        });
    }

    @Test
    void dryRun이면_비교만_하고_저장하지_않는다() throws Exception {
        uploaded(77L, TEXT, true);
        when(manualRepository.findAllNotDeleted("DELETE")).thenReturn(List.of(manual(5L, 77L, "m.txt")));

        Result r = service.backfill(true);

        assertThat(r.dryRun()).isTrue();
        assertThat(r.items()).singleElement().extracting(ManualChunkBackfillService.Item::status).isEqualTo(Status.WOULD_BACKFILL);
        verify(chunkRepository, never()).saveAll(any());
    }

    @Test
    void 이미_청크가_있으면_파일을_읽지_않고_건너뛴다() {
        when(manualRepository.findAllNotDeleted("DELETE")).thenReturn(List.of(manual(5L, 77L, "m.txt")));
        when(chunkRepository.countByCompanyIdAndFileId(COMPANY, 77L)).thenReturn(9L);

        Result r = service.backfill(false);

        assertThat(r.items()).singleElement().extracting(ManualChunkBackfillService.Item::status).isEqualTo(Status.ALREADY_PRESENT);
        verifyNoInteractions(fileService);
        verify(chunkRepository, never()).saveAll(any());
    }

    @Test
    void 벡터_수가_다르면_저장하지_않고_MISMATCH로_보고한다() throws Exception {
        List<TextSegment> segs = uploaded(77L, TEXT, false);
        store.add(Embedding.from(new float[]{1f, 0f}), segs.get(0)); // 벡터가 하나만 남아 있는 상태
        when(manualRepository.findAllNotDeleted("DELETE")).thenReturn(List.of(manual(5L, 77L, "m.txt")));

        Result r = service.backfill(false);

        assertThat(r.items()).singleElement().satisfies(i -> {
            assertThat(i.status()).isEqualTo(Status.MISMATCH);
            assertThat(i.reason()).contains("벡터 수 1");
        });
        verify(chunkRepository, never()).saveAll(any());
    }

    @Test
    void 원본_파일이_벡터와_다르면_저장하지_않는다() throws Exception {
        uploaded(77L, TEXT, true);
        // 원본 파일이 바뀐 경우(같은 청크 수, 다른 문장)
        when(fileService.loadAsResource(any())).thenReturn(new ByteArrayResource(
                TEXT.replace("차감됩니다", "차감돼요").getBytes(StandardCharsets.UTF_8)));
        when(manualRepository.findAllNotDeleted("DELETE")).thenReturn(List.of(manual(5L, 77L, "m.txt")));

        Result r = service.backfill(false);

        assertThat(r.items()).singleElement().extracting(ManualChunkBackfillService.Item::status).isEqualTo(Status.MISMATCH);
        verify(chunkRepository, never()).saveAll(any());
    }

    @Test
    void 한_파일이_실패해도_다른_파일은_계속_처리한다() throws Exception {
        uploaded(78L, TEXT, true);
        when(fileService.loadAsResource(argThat(f -> f != null && "chat/77".equals(f.getObjectKey()))))
                .thenThrow(new RuntimeException("s3 down"));
        when(manualRepository.findAllNotDeleted("DELETE"))
                .thenReturn(List.of(manual(5L, 77L, "a.txt"), manual(6L, 78L, "b.txt")));

        Result r = service.backfill(false);

        assertThat(r.items()).extracting(ManualChunkBackfillService.Item::status)
                .containsExactly(Status.FAILED, Status.BACKFILLED);
        assertThat(r.counts()).containsEntry(Status.FAILED, 1L).containsEntry(Status.BACKFILLED, 1L);
        verify(chunkRepository, times(1)).saveAll(any());
    }

    @Test
    void 다른_회사의_벡터는_비교_대상에_넣지_않는다() throws Exception {
        List<TextSegment> segs = uploaded(77L, TEXT, true);
        // 같은 file_id 를 단 다른 회사의 벡터(있어서는 안 되지만, 섞여도 비교에 들어가면 안 된다)
        TextSegment other = TextSegment.from("다른 회사 내용", segs.get(0).metadata().copy().put("company_id", "2"));
        store.add(Embedding.from(new float[]{1f, 0f}), other);
        when(manualRepository.findAllNotDeleted("DELETE")).thenReturn(List.of(manual(5L, 77L, "m.txt")));

        Result r = service.backfill(false);

        assertThat(r.items()).singleElement().satisfies(i -> {
            assertThat(i.status()).isEqualTo(Status.BACKFILLED);
            assertThat(i.vectors()).isEqualTo(segs.size());
        });
    }
}
