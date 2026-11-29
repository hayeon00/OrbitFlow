package com.finalproj.orbitflow.chatbot.manual.service;

import com.finalproj.orbitflow.chatbot.chorma.service.ChromaVectorService;
import com.finalproj.orbitflow.chatbot.manual.entity.ManualChunk;
import com.finalproj.orbitflow.chatbot.manual.entity.ManualMetadata;
import com.finalproj.orbitflow.chatbot.manual.repository.ManualChunkRepository;
import com.finalproj.orbitflow.chatbot.manual.repository.ManualRepository;
import com.finalproj.orbitflow.chatbot.manualcategory.entity.ManualCategory;
import com.finalproj.orbitflow.chatbot.manualcategory.repository.ManualCategoryRepository;
import com.finalproj.orbitflow.global.file.entity.File;
import com.finalproj.orbitflow.global.file.service.FileService;
import com.finalproj.orbitflow.hr.company.entity.Company;
import com.finalproj.orbitflow.hr.employee.entity.Employee;
import com.finalproj.orbitflow.hr.employee.repository.EmployeeRepository;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import dev.langchain4j.store.embedding.chroma.ChromaEmbeddingStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mockito.ArgumentCaptor;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 실제 Chroma 를 거친 왕복 확인: 운영 업로드 경로로 실제 매뉴얼을 Chroma 에 저장한 뒤, 백필이 Chroma 에서 읽은
 * index·원문과 원본 재분할 결과를 비교해 모두 같다고 판정하는지 본다. Chroma 가 메타데이터 타입이나 공백을 바꾸면 여기서 드러난다.
 *
 * <p>임베딩은 상수 벡터를 써서 API 비용이 없다. 평가 전용 Chroma(기본 http://localhost:18000)가 필요하다.
 * 실행: RAG_BACKFILL_CHROMA_CHECK=true sh ./gradlew cleanTest test --tests '*ManualChunkBackfillChromaCheckTest*'</p>
 */
@EnabledIfEnvironmentVariable(named = "RAG_BACKFILL_CHROMA_CHECK", matches = "true")
class ManualChunkBackfillChromaCheckTest {

    private static final Path MANUAL = Path.of("docs/rag-chunking-eval/manual/formats/orbitflow-user-manual.txt");

    @Test
    void 운영_업로드로_저장한_Chroma_벡터와_백필_재분할_결과가_모두_같다() throws Exception {
        String url = Optional.ofNullable(System.getenv("RAG_EVAL_CHROMA_URL")).orElse("http://localhost:18000");
        ChromaEmbeddingStore chroma = ChromaEmbeddingStore.builder().baseUrl(url)
                .collectionName("bfcheck_" + Long.toString(System.currentTimeMillis(), 36))
                .timeout(Duration.ofSeconds(30)).build();
        try {
            byte[] bytes = Files.readAllBytes(MANUAL);
            EmbeddingModel embedding = mock(EmbeddingModel.class);
            when(embedding.embedAll(anyList())).thenAnswer(inv -> {
                List<TextSegment> segs = inv.getArgument(0);
                List<Embedding> out = new ArrayList<>();
                segs.forEach(s -> out.add(Embedding.from(new float[]{1f, 0.5f, 0.25f})));
                return Response.from(out);
            });
            when(embedding.embed(anyString())).thenReturn(Response.from(Embedding.from(new float[]{1f, 0.5f, 0.25f})));

            // 1) 운영 업로드 경로로 Chroma 에 저장 (manual_chunk 는 일부러 저장하지 않은 '기존 매뉴얼' 상태를 만든다)
            Company company = mock(Company.class);
            when(company.getId()).thenReturn(1L);
            Employee employee = mock(Employee.class);
            when(employee.getCompany()).thenReturn(company);
            EmployeeRepository employees = mock(EmployeeRepository.class);
            when(employees.findById(10L)).thenReturn(Optional.of(employee));
            ManualCategory category = mock(ManualCategory.class);
            when(category.getId()).thenReturn(3L);
            ManualCategoryRepository categories = mock(ManualCategoryRepository.class);
            when(categories.findByIdAndCompanyIdAndIsActiveTrue(3L, 1L)).thenReturn(Optional.of(category));
            FileService files = mock(FileService.class);
            when(files.upload(eq(1L), any(), any())).thenReturn(File.builder().id(501L).objectKey("chat/501").build());
            when(files.loadAsResource(any())).thenReturn(new ByteArrayResource(bytes));
            ManualChunkRepository uploadChunks = mock(ManualChunkRepository.class);
            ManualUploadService upload = new ManualUploadService(mock(ManualRepository.class), categories, employees,
                    mock(ManualRepository.class), files, embedding, chroma, mock(ChromaVectorService.class), uploadChunks);
            upload.uploadAndIndexingManual(new MockMultipartFile("file", "orbitflow-user-manual.txt", "text/plain", bytes), 3L, 10L);

            // 2) 백필: Chroma 에서 읽은 벡터와 원본 재분할 결과 비교 후 저장
            ManualRepository manuals = mock(ManualRepository.class);
            when(manuals.findAllNotDeleted("DELETE")).thenReturn(List.of(ManualMetadata.builder().id(9L).company(company)
                    .category(category).file(File.builder().id(501L).objectKey("chat/501").build())
                    .fileName("orbitflow-user-manual.txt").filePath("chat/501").status("SUCCESS").isActive(true).build()));
            ManualChunkRepository backfillChunks = mock(ManualChunkRepository.class);
            ManualChunkBackfillService backfill = new ManualChunkBackfillService(manuals, backfillChunks, files, embedding,
                    chroma, new TransactionTemplate(mock(PlatformTransactionManager.class)));

            ManualChunkBackfillService.Result r = backfill.backfill(false);

            assertThat(r.items()).singleElement().satisfies(i -> {
                assertThat(i.status()).as(i.reason()).isEqualTo(ManualChunkBackfillService.Status.BACKFILLED);
                assertThat(i.chunks()).isEqualTo(94);
                assertThat(i.vectors()).isEqualTo(94);
            });

            // 업로드 때 저장했을 청크 원문과 백필로 저장한 원문이 같다
            @SuppressWarnings("unchecked")
            ArgumentCaptor<List<ManualChunk>> atUpload = ArgumentCaptor.forClass(List.class);
            verify(uploadChunks).saveAll(atUpload.capture());
            @SuppressWarnings("unchecked")
            ArgumentCaptor<List<ManualChunk>> atBackfill = ArgumentCaptor.forClass(List.class);
            verify(backfillChunks).saveAll(atBackfill.capture());
            assertThat(atBackfill.getValue()).extracting(ManualChunk::getChunkIndex, ManualChunk::getContent)
                    .containsExactlyElementsOf(atUpload.getValue().stream()
                            .map(c -> org.assertj.core.groups.Tuple.tuple(c.getChunkIndex(), c.getContent())).toList());
        } finally {
            chroma.removeAll();
        }
    }
}
