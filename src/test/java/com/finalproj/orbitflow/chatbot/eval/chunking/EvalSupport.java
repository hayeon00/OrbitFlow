package com.finalproj.orbitflow.chatbot.eval.chunking;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.finalproj.orbitflow.chatbot.chorma.service.ChromaVectorService;
import com.finalproj.orbitflow.chatbot.manual.entity.ManualMetadata;
import com.finalproj.orbitflow.chatbot.manual.repository.ManualRepository;
import com.finalproj.orbitflow.chatbot.manual.service.ManualUploadService;
import com.finalproj.orbitflow.chatbot.manualcategory.entity.ManualCategory;
import com.finalproj.orbitflow.chatbot.manualcategory.repository.ManualCategoryRepository;
import com.finalproj.orbitflow.global.file.entity.File;
import com.finalproj.orbitflow.global.file.service.FileService;
import com.finalproj.orbitflow.hr.company.entity.Company;
import com.finalproj.orbitflow.hr.employee.entity.Employee;
import com.finalproj.orbitflow.hr.employee.repository.EmployeeRepository;
import dev.langchain4j.data.document.Document;
import dev.langchain4j.data.document.parser.TextDocumentParser;
import dev.langchain4j.data.document.parser.apache.pdfbox.ApachePdfBoxDocumentParser;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import dev.langchain4j.store.embedding.EmbeddingSearchRequest;
import dev.langchain4j.store.embedding.EmbeddingSearchResult;
import dev.langchain4j.store.embedding.EmbeddingStore;
import dev.langchain4j.store.embedding.filter.Filter;
import org.apache.poi.hwpf.HWPFDocument;
import org.apache.poi.hwpf.extractor.WordExtractor;
import org.springframework.mock.web.MockMultipartFile;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 청킹 평가 공통 도구: 경로, 파서, 운영 업로드 경로 재현, JSON 저장. */
final class EvalSupport {

    static final Path ROOT = Path.of("docs/rag-chunking-eval");
    static final Path MANUAL_DIR = ROOT.resolve("manual");
    static final Path MANUAL_MD = MANUAL_DIR.resolve("orbitflow-user-manual.md");
    static final Path FORMATS = MANUAL_DIR.resolve("formats");
    static final Path UPLOAD_FILE = FORMATS.resolve("orbitflow-user-manual.txt");
    static final Path DATASET = ROOT.resolve("dataset/questions.json");
    static final Path RESULTS = ROOT.resolve("results");

    static final ObjectMapper JSON = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);

    private EvalSupport() {
    }

    static String sha256(Path p) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        return HexFormat.of().formatHex(md.digest(Files.readAllBytes(p)));
    }

    static String sha256(String s) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        return HexFormat.of().formatHex(md.digest(s.getBytes(StandardCharsets.UTF_8)));
    }

    static void write(Path p, Object value) throws Exception {
        Files.createDirectories(p.getParent());
        JSON.writeValue(p.toFile(), value);
    }

    // ------------------------------------------------------------------ 운영 코드와 같은 파서

    static String parseTxt(Path p) throws Exception {
        try (InputStream in = Files.newInputStream(p)) {
            return new TextDocumentParser().parse(in).text();
        }
    }

    static String parsePdf(Path p) throws Exception {
        try (InputStream in = Files.newInputStream(p)) {
            return new ApachePdfBoxDocumentParser().parse(in).text();
        }
    }

    /** ManualUploadService.extractTextFromDoc 과 같은 방식 */
    static String parseDoc(Path p) throws Exception {
        try (InputStream in = Files.newInputStream(p);
             HWPFDocument doc = new HWPFDocument(in);
             WordExtractor ex = new WordExtractor(doc)) {
            return ex.getText();
        }
    }

    // ------------------------------------------------------------------ 운영 업로드 경로로 청크 생성 (API 없음)

    /**
     * 실제 {@link ManualUploadService#uploadAndIndexingManual} 을 호출해 운영과 똑같은 청크를 얻는다.
     * 임베딩은 0 벡터(가짜), 저장소는 메모리 캡처로 대체하므로 외부 API 비용이 없다.
     */
    static List<TextSegment> productionChunks(Path file) throws Exception {
        CapturingStore store = new CapturingStore();
        EmbeddingModel fakeEmbedding = new EmbeddingModel() {
            @Override
            public Response<List<Embedding>> embedAll(List<TextSegment> segments) {
                List<Embedding> out = new ArrayList<>();
                for (int i = 0; i < segments.size(); i++) out.add(Embedding.from(new float[]{0f}));
                return Response.from(out);
            }
        };
        ManualUploadService upload = uploadService(fakeEmbedding, store, 1L, 10L);
        upload.uploadAndIndexingManual(
                new MockMultipartFile("file", file.getFileName().toString(), "text/plain", Files.readAllBytes(file)),
                10L, 1L);
        return store.segments;
    }

    /** 회사 1 / 카테고리 categoryId / 사원 1 을 가진 메모리 DB 로 운영 서비스 조립 */
    static ManualUploadService uploadService(EmbeddingModel embeddingModel, EmbeddingStore<TextSegment> store,
                                             long companyId, long categoryId) {
        return uploadService(embeddingModel, store, companyId, categoryId, new ArrayList<>());
    }

    static ManualUploadService uploadService(EmbeddingModel embeddingModel, EmbeddingStore<TextSegment> store,
                                             long companyId, long categoryId, List<ManualMetadata> manuals) {
        Company company = mock(Company.class);
        when(company.getId()).thenReturn(companyId);
        Employee employee = mock(Employee.class);
        when(employee.getCompany()).thenReturn(company);
        EmployeeRepository employeeRepository = mock(EmployeeRepository.class);
        when(employeeRepository.findById(anyLong())).thenReturn(Optional.of(employee));

        ManualCategory category = mock(ManualCategory.class);
        when(category.getId()).thenReturn(categoryId);
        ManualCategoryRepository categoryRepository = mock(ManualCategoryRepository.class);
        when(categoryRepository.findByIdAndCompanyIdAndIsActiveTrue(anyLong(), anyLong()))
                .thenReturn(Optional.of(category));

        AtomicLong fileSeq = new AtomicLong(1000);
        FileService fileService = mock(FileService.class);
        try {
            when(fileService.upload(anyLong(), any(), any())).thenAnswer(inv -> {
                long id = fileSeq.incrementAndGet();
                return File.builder().id(id).objectKey("eval/" + id).build();
            });
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        ManualRepository manualRepository = manualRepository(manuals, company);
        ChromaVectorService vectorService = mock(ChromaVectorService.class);
        return new ManualUploadService(manualRepository, categoryRepository, employeeRepository,
                manualRepository, fileService, embeddingModel, store, vectorService,
                org.mockito.Mockito.mock(com.finalproj.orbitflow.chatbot.manual.repository.ManualChunkRepository.class));
    }

    static ManualRepository manualRepository(List<ManualMetadata> manuals, Company company) {
        AtomicLong seq = new AtomicLong(1);
        ManualRepository repo = mock(ManualRepository.class);
        when(repo.save(any())).thenAnswer(inv -> {
            ManualMetadata m = inv.getArgument(0);
            if (m.getId() == null) {
                setField(m, "id", seq.getAndIncrement());
                setField(m, "createdAt", Instant.parse("2026-11-28T00:00:00Z"));
                setField(m, "company", company);
                manuals.add(m);
            }
            return m;
        });
        when(repo.findAllByCompanyIdAndIsActiveTrueOrderByIdDesc(anyLong())).thenAnswer(inv ->
                manuals.stream().filter(ManualMetadata::getIsActive).toList());
        when(repo.findByCompanyIdAndCategoryIdAndIsActiveTrueOrderByIdDesc(anyLong(), anyLong())).thenAnswer(inv ->
                manuals.stream().filter(ManualMetadata::getIsActive).toList());
        return repo;
    }

    static void setField(Object target, String name, Object value) {
        try {
            Class<?> c = target.getClass();
            while (c != null) {
                try {
                    Field f = c.getDeclaredField(name);
                    f.setAccessible(true);
                    f.set(target, value);
                    return;
                } catch (NoSuchFieldException e) {
                    c = c.getSuperclass();
                }
            }
            throw new IllegalArgumentException(name);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    /** addAll 로 들어온 세그먼트를 순서대로 보관하는 저장소 (검색은 지원하지 않음) */
    static final class CapturingStore implements EmbeddingStore<TextSegment> {
        final List<TextSegment> segments = new ArrayList<>();

        @Override public String add(Embedding embedding) { throw new UnsupportedOperationException(); }
        @Override public void add(String id, Embedding embedding) { throw new UnsupportedOperationException(); }
        @Override public String add(Embedding embedding, TextSegment segment) {
            segments.add(segment);
            return UUID.randomUUID().toString();
        }
        @Override public List<String> addAll(List<Embedding> embeddings) { throw new UnsupportedOperationException(); }
        @Override public List<String> addAll(List<Embedding> embeddings, List<TextSegment> segs) {
            segments.addAll(segs);
            return segs.stream().map(s -> UUID.randomUUID().toString()).toList();
        }
        @Override public void removeAll(Filter filter) { }
        @Override public EmbeddingSearchResult<TextSegment> search(EmbeddingSearchRequest request) {
            throw new UnsupportedOperationException();
        }
    }
}
