package com.finalproj.orbitflow.chatbot.eval.chunking;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.finalproj.orbitflow.chatbot.chatbot.repository.ChatConversationRepository;
import com.finalproj.orbitflow.chatbot.chatbot.repository.ChatMessageRepository;
import com.finalproj.orbitflow.chatbot.chatbot.search.HybridRetrieval;
import com.finalproj.orbitflow.chatbot.chatbot.search.KeywordSearchService;
import com.finalproj.orbitflow.chatbot.chatbot.service.ChatService;
import com.finalproj.orbitflow.chatbot.manual.entity.ManualChunk;
import com.finalproj.orbitflow.chatbot.manual.repository.ManualChunkRepository;
import com.finalproj.orbitflow.chatbot.eval.chunking.ChunkingStrategies.Chunk;
import com.finalproj.orbitflow.chatbot.eval.chunking.ChunkingStrategies.Strategy;
import com.finalproj.orbitflow.chatbot.eval.chunking.EvalDataset.Evidence;
import com.finalproj.orbitflow.chatbot.eval.chunking.EvalDataset.Judgement;
import com.finalproj.orbitflow.chatbot.eval.chunking.EvalDataset.Question;
import com.finalproj.orbitflow.chatbot.eval.chunking.SourceText.Span;
import com.finalproj.orbitflow.chatbot.manual.entity.ManualMetadata;
import com.finalproj.orbitflow.chatbot.manual.service.ManualUploadService;
import com.finalproj.orbitflow.chatbot.manualcategory.entity.ManualCategory;
import com.finalproj.orbitflow.chatbot.manualcategory.repository.ManualCategoryRepository;
import com.finalproj.orbitflow.global.file.entity.File;
import com.finalproj.orbitflow.hr.company.entity.Company;
import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.chat.ChatLanguageModel;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.model.openai.OpenAiEmbeddingModel;
import dev.langchain4j.model.output.Response;
import dev.langchain4j.store.embedding.*;
import dev.langchain4j.store.embedding.chroma.ChromaEmbeddingStore;
import dev.langchain4j.store.embedding.filter.Filter;
import dev.langchain4j.store.embedding.inmemory.InMemoryEmbeddingStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.mock.web.MockMultipartFile;

import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

import static dev.langchain4j.store.embedding.filter.MetadataFilterBuilder.metadataKey;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 청킹 설정별 검색 품질(임베딩 API)과 최종 답변 품질(임베딩 + LLM API) 측정.
 *
 * <pre>
 * 환경 변수
 *   RAG_CHUNK_EVAL=online|all                 (필수, 비용 발생)
 *   RAG_CHUNK_PHASE=retrieval|answer          (기본 retrieval)
 *   RAG_CHUNK_CONFIGS=recursive_s500_o100,... (retrieval 대상, 기본: 오프라인과 같은 18개)
 *   RAG_CHUNK_ANSWER_CONFIGS=recursive_s500_o100,...  (answer 대상)
 *   RAG_CHUNK_REPEATS=1                       (answer 반복 횟수, 응답 시간 측정용)
 *   RAG_CHUNK_LABEL=run1                      (결과 폴더 이름)
 *   RAG_EVAL_CHROMA_URL=http://localhost:18000
 *   RAG_CHUNK_ALLOW_INMEMORY=true             (Chroma 미기동 시 메모리 저장소 허용, 결과에 기록)
 *   RAG_CHUNK_DATASET=dataset/questions.json  (질문 파일, 기본 v1.0 67문항)
 *   RAG_CHUNK_RETRIEVERS=vector,bm25,hybrid_rrf (retrieval 검색 방식, 기본 vector)
 *   RAG_CHUNK_RETRIEVER=vector|hybrid_rrf|prod_hybrid (answer 검색 방식, 기본 vector.
 *                                             hybrid_rrf = 평가용 저장소 래퍼, prod_hybrid = 운영 HybridRetrieval 경로)
 * </pre>
 *
 * 통제 변수: 같은 매뉴얼(TXT), 같은 파서, 같은 임베딩 모델(text-embedding-3-small), 같은 검색 요청
 * (메타데이터 필터 + 후보 50 + minScore 0.0), 같은 Top-K(5)와 인접 확장, 같은 LLM·프롬프트(운영 ChatService 그대로).
 * 설정마다 별도 Chroma 컬렉션을 새로 만들어 이전 실험 데이터가 섞이지 않게 한다.
 */
@EnabledIfEnvironmentVariable(named = "RAG_CHUNK_EVAL", matches = "online|all")
class ChunkingOnlineEvaluationTest {

    static final long COMPANY = 1L;
    static final long CATEGORY = 10L;
    static final long FILE_ID = 1001L;
    static final String FILE_NAME = "orbitflow-user-manual.txt";
    static final String BASELINE = "recursive_s500_o100";
    static final int[] KS = {1, 3, 5, 10};

    private final ObjectMapper om = EvalSupport.JSON;
    private String label;
    private Path out;
    private String chromaUrl;
    private boolean chromaAvailable;
    private CachingEmbeddingModel cachingEmbedding;
    private EmbeddingModel rawEmbedding;
    private String apiKey;

    @Test
    void evaluate() throws Exception {
        label = env("RAG_CHUNK_LABEL", "run-" + Instant.now().toString().substring(0, 10));
        out = EvalSupport.RESULTS.resolve("online").resolve(label);
        Files.createDirectories(out);
        chromaUrl = env("RAG_EVAL_CHROMA_URL", "http://localhost:18000");
        chromaAvailable = ping(chromaUrl + "/api/v1/heartbeat");
        if (!chromaAvailable && !"true".equals(System.getenv("RAG_CHUNK_ALLOW_INMEMORY"))) {
            throw new IllegalStateException("Chroma not reachable at " + chromaUrl
                    + " (set RAG_CHUNK_ALLOW_INMEMORY=true to use in-memory store)");
        }
        apiKey = loadApiKey();
        rawEmbedding = OpenAiEmbeddingModel.builder().apiKey(apiKey).modelName("text-embedding-3-small")
                .timeout(Duration.ofSeconds(20)).maxRetries(2).build();
        cachingEmbedding = new CachingEmbeddingModel(rawEmbedding, Path.of("build/rag-chunking/embedding-cache"));

        long t0 = System.nanoTime();
        String parsed = EvalSupport.parseTxt(EvalSupport.UPLOAD_FILE);
        long parseMs = (System.nanoTime() - t0) / 1_000_000;
        SourceText source = new SourceText(parsed);
        Path datasetPath = EvalSupport.ROOT.resolve(env("RAG_CHUNK_DATASET", "dataset/questions.json"));
        EvalDataset ds = new EvalDataset(source, datasetPath);
        if (!ds.manualSha256.equals(EvalSupport.sha256(EvalSupport.MANUAL_MD))) {
            throw new IllegalStateException("manual hash differs from dataset; refuse to run");
        }

        Map<String, Object> env = new LinkedHashMap<>();
        env.put("label", label);
        env.put("startedAt", Instant.now().toString());
        env.put("vectorStore", chromaAvailable ? "chroma " + chromaUrl : "in-memory (exact cosine)");
        env.put("embeddingModel", "text-embedding-3-small");
        env.put("llm", "gpt-4o-mini temperature 0.0 (ChatbotConfig 동일)");
        env.put("manualSha256", ds.manualSha256);
        env.put("datasetVersion", ds.version);
        env.put("dataset", EvalSupport.ROOT.relativize(datasetPath).toString());
        env.put("javaVersion", System.getProperty("java.version"));
        env.put("os", System.getProperty("os.name") + " " + System.getProperty("os.version"));
        env.put("parseMs", parseMs);

        // 경계 질문 집합은 Baseline 청크 기준으로 고정
        List<Chunk> baselineChunks = ChunkingStrategies.recursive(500, 100).split(parsed);
        Set<String> boundaryIds = boundaryQuestions(ds, source.locate(baselineChunks.stream().map(Chunk::body).toList()));
        env.put("boundaryQuestionsOnBaseline", boundaryIds);

        String phase = env("RAG_CHUNK_PHASE", "retrieval");
        if (phase.equals("retrieval")) {
            runRetrieval(parsed, source, ds, boundaryIds, env);
        } else if (phase.equals("answer")) {
            runAnswers(parsed, source, ds, boundaryIds, env);
        } else {
            throw new IllegalArgumentException(phase);
        }
    }

    // ================================================================== retrieval

    private void runRetrieval(String parsed, SourceText source, EvalDataset ds, Set<String> boundaryIds,
                              Map<String, Object> env) throws Exception {
        List<Strategy> strategies = selectStrategies(env("RAG_CHUNK_CONFIGS", ""));
        List<Map<String, Object>> summaries = new ArrayList<>();
        for (Strategy s : strategies) {
            long c0 = System.nanoTime();
            List<Chunk> chunks = s.split(parsed);
            long chunkMs = (System.nanoTime() - c0) / 1_000_000;
            List<Span> spans = source.locate(chunks.stream().map(Chunk::body).toList());

            long apiMsBefore = cachingEmbedding.apiMs.get();
            long apiTextsBefore = cachingEmbedding.apiTexts.get();
            long apiTokensBefore = cachingEmbedding.apiTokens.get();
            long e0 = System.nanoTime();
            List<TextSegment> segments = segments(chunks);
            List<Embedding> vectors = cachingEmbedding.embedAll(segments).content();
            long embedWallMs = (System.nanoTime() - e0) / 1_000_000;

            EmbeddingStore<TextSegment> store = newStore(s.id());
            long s0 = System.nanoTime();
            store.addAll(vectors, segments);
            long storeMs = (System.nanoTime() - s0) / 1_000_000;

            List<String> retrievers = Arrays.asList(env("RAG_CHUNK_RETRIEVERS", "vector").split(","));
            HybridSearch.Bm25Index bm25 = new HybridSearch.Bm25Index(chunks.stream().map(Chunk::text).toList());
            Map<String, List<Map<String, Object>>> perQBy = new LinkedHashMap<>();
            Map<String, List<Long>> searchMsBy = new LinkedHashMap<>();
            for (String rv : retrievers) {
                if (!Set.of("vector", "bm25", "hybrid_rrf").contains(rv)) throw new IllegalArgumentException(rv);
                perQBy.put(rv, new ArrayList<>());
                searchMsBy.put(rv, new ArrayList<>());
            }
            for (Question q : ds.questions) {
                Embedding qv = cachingEmbedding.embed(q.question()).content();
                for (String rv : retrievers) {
                    long q0 = System.nanoTime();
                    List<EmbeddingMatch<TextSegment>> matches = switch (rv) {
                        case "vector" -> store.search(request(qv)).matches();
                        case "bm25" -> bm25Matches(bm25, q.question(), segments, vectors);
                        default -> hybridMatches(store.search(request(qv)).matches(), bm25Matches(bm25, q.question(), segments, vectors));
                    };
                    searchMsBy.get(rv).add((System.nanoTime() - q0) / 1_000_000);
                    perQBy.get(rv).add(retrievalMetrics(q, matches, chunks, spans, boundaryIds.contains(q.id())));
                }
            }
            for (String rv : retrievers) {
            String cid = rv.equals("vector") ? s.id() : s.id() + "__" + rv;
            List<Map<String, Object>> perQ = perQBy.get(rv);
            List<Long> searchMs = searchMsBy.get(rv);

            Map<String, Object> idx = new LinkedHashMap<>();
            idx.put("chunkCount", chunks.size());
            idx.put("chunkMs", chunkMs);
            idx.put("embedWallMs", embedWallMs);
            idx.put("embedApiMs", cachingEmbedding.apiMs.get() - apiMsBefore);
            idx.put("embedApiTexts", cachingEmbedding.apiTexts.get() - apiTextsBefore);
            idx.put("embedApiTokens", cachingEmbedding.apiTokens.get() - apiTokensBefore);
            idx.put("vectorStoreAddMs", storeMs);
            idx.put("vectorCount", chunks.size());
            idx.put("estimatedVectorBytes", (long) chunks.size() * 1536 * 4);
            idx.put("chunkTextBytes", chunks.stream().mapToLong(c -> c.text().getBytes(StandardCharsets.UTF_8).length).sum());

            Map<String, Object> summary = aggregateRetrieval(cid, perQ, idx, searchMs);
            summaries.add(summary);
            Map<String, Object> dump = new LinkedHashMap<>();
            dump.put("config", cid);
            dump.put("retriever", rv);
            dump.put("indexing", idx);
            dump.put("summary", summary);
            dump.put("questions", perQ);
            EvalSupport.write(out.resolve("retrieval/" + cid + ".json"), dump);
            }
            dropStore(store);
        }
        env.put("finishedAt", Instant.now().toString());
        env.put("embeddingApiTokensTotal", cachingEmbedding.apiTokens.get());
        env.put("embeddingApiTextsTotal", cachingEmbedding.apiTexts.get());
        env.put("embeddingCacheHits", cachingEmbedding.cacheHits.get());
        EvalSupport.write(out.resolve("retrieval-summary.json"), Map.of("environment", env, "configs", summaries));
        Files.writeString(out.resolve("retrieval-summary.md"), retrievalMarkdown(env, summaries));
    }

    private Map<String, Object> retrievalMetrics(Question q, List<EmbeddingMatch<TextSegment>> matches,
                                                 List<Chunk> chunks, List<Span> spans, boolean boundary) {
        List<EmbeddingMatch<TextSegment>> ranked = topDistinct(matches, 10);
        List<Integer> rankedIdx = ranked.stream().map(m -> Integer.parseInt(m.embedded().metadata().getString("index"))).toList();
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("id", q.id());
        r.put("split", q.split());
        r.put("type", q.type());
        r.put("answerable", q.answerable());
        r.put("boundaryOnBaseline", boundary);
        List<Map<String, Object>> top = new ArrayList<>();
        for (int i = 0; i < ranked.size(); i++) {
            int ci = rankedIdx.get(i);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("rank", i + 1);
            m.put("chunk", ci);
            m.put("score", round(ranked.get(i).score()));
            m.put("start", spans.get(ci).start());
            m.put("end", spans.get(ci).end());
            m.put("relevant", q.answerable() && relevant(spans.get(ci), q.evidence()));
            m.put("preview", preview(chunks.get(ci).text()));
            top.add(m);
        }
        r.put("top10", top);
        r.put("top1Score", ranked.isEmpty() ? 0 : round(ranked.get(0).score()));
        if (!q.answerable()) return r;

        for (int k : KS) {
            List<Span> topK = rankedIdx.stream().limit(k).map(spans::get).toList();
            double recall = recall(q, topK);
            long rel = topK.stream().filter(s -> relevant(s, q.evidence())).count();
            r.put("hit@" + k, rel > 0);
            r.put("recall@" + k, recall);
            r.put("allEvidence@" + k, recall >= 1.0);
            r.put("precision@" + k, round((double) rel / k));
        }
        int firstRel = 0;
        for (int i = 0; i < rankedIdx.size(); i++) {
            if (relevant(spans.get(rankedIdx.get(i)), q.evidence())) { firstRel = i + 1; break; }
        }
        r.put("rr", firstRel == 0 ? 0.0 : round(1.0 / firstRel));
        r.put("firstRelevantRank", firstRel);

        // 실제 LLM 컨텍스트 (top5 + index ±1 인접 청크, 운영 ChatService 와 동일 규칙)
        List<Integer> top5 = rankedIdx.stream().limit(5).toList();
        Set<Integer> ctx = new TreeSet<>(top5);
        for (int i : top5) {
            if (i - 1 >= 0) ctx.add(i - 1);
            if (i + 1 < chunks.size()) ctx.add(i + 1);
        }
        List<Span> ctxSpans = ctx.stream().map(spans::get).toList();
        double ctxRecall = recall(q, ctxSpans);
        r.put("contextChunks", new ArrayList<>(ctx));
        r.put("contextRecall", ctxRecall);
        r.put("contextAllEvidence", ctxRecall >= 1.0);
        r.put("contextChars", ctx.stream().mapToInt(i -> chunks.get(i).text().length()).sum());

        // 상위 5개 중 불필요(무관) 또는 중복(상위 청크와 50% 이상 겹침) 비율
        int wasted = 0;
        for (int i = 0; i < top5.size(); i++) {
            Span s = spans.get(top5.get(i));
            boolean irrelevant = !relevant(s, q.evidence());
            List<Span> higher = top5.subList(0, i).stream().map(spans::get).toList();
            boolean redundant = s.length() > 0 && SourceText.coveredChars(s, higher) * 2 >= s.length();
            if (irrelevant || redundant) wasted++;
        }
        r.put("wastedRatio@5", round((double) wasted / Math.max(1, top5.size())));
        return r;
    }

    /** 근거 완전 포함 비율. ALL: 포함된 근거 수 / 전체, ANY: 하나라도 포함되면 1 */
    private static double recall(Question q, List<Span> spans) {
        if (q.evidence().isEmpty()) return 0;
        int full = 0;
        for (Evidence e : q.evidence()) {
            if (SourceText.coveredChars(e.span(), spans) >= e.span().length()) full++;
        }
        if (q.evidenceMode().equals("ANY")) return full > 0 ? 1.0 : 0.0;
        return round((double) full / q.evidence().size());
    }

    /** 청크가 어떤 근거 범위와 min(30자, 근거 길이) 이상 겹치면 관련 청크 */
    private static boolean relevant(Span chunk, List<Evidence> evidence) {
        for (Evidence e : evidence) {
            int need = Math.min(30, e.span().length());
            if (chunk.overlap(e.span()) >= need) return true;
        }
        return false;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> aggregateRetrieval(String id, List<Map<String, Object>> perQ,
                                                   Map<String, Object> idx, List<Long> searchMs) {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("config", id);
        s.put("chunkCount", idx.get("chunkCount"));
        for (String subset : List.of("all", "dev", "test")) {
            List<Map<String, Object>> rows = perQ.stream()
                    .filter(r -> (boolean) r.get("answerable"))
                    .filter(r -> subset.equals("all") || subset.equals(r.get("split")))
                    .toList();
            s.put(subset, block(rows));
        }
        s.put("boundary", block(perQ.stream().filter(r -> (boolean) r.get("boundaryOnBaseline")).toList()));
        s.put("paraphrase", block(perQ.stream().filter(r -> "PARAPHRASE".equals(r.get("type"))).toList()));
        s.put("composite", block(perQ.stream().filter(r -> Set.of("MULTI_CHUNK", "COMPOSITE", "MULTI_PARAGRAPH")
                .contains(r.get("type"))).toList()));
        s.put("table", block(perQ.stream().filter(r -> "TABLE_LIST".equals(r.get("type"))).toList()));
        List<Map<String, Object>> unans = perQ.stream().filter(r -> !(boolean) r.get("answerable")).toList();
        List<Map<String, Object>> ans = perQ.stream().filter(r -> (boolean) r.get("answerable")).toList();
        s.put("unanswerableTop1ScoreMean", round(unans.stream().mapToDouble(r -> ((Number) r.get("top1Score")).doubleValue()).average().orElse(0)));
        s.put("answerableTop1ScoreMean", round(ans.stream().mapToDouble(r -> ((Number) r.get("top1Score")).doubleValue()).average().orElse(0)));
        s.put("unanswerableTop1ScoreMax", round(unans.stream().mapToDouble(r -> ((Number) r.get("top1Score")).doubleValue()).max().orElse(0)));
        s.put("answerableTop1ScoreMin", round(ans.stream().mapToDouble(r -> ((Number) r.get("top1Score")).doubleValue()).min().orElse(0)));
        s.put("searchMsMean", round(searchMs.stream().mapToLong(Long::longValue).average().orElse(0)));
        s.put("searchMsP95", percentile(searchMs, 95));
        s.put("indexing", idx);
        return s;
    }

    private static Map<String, Object> block(List<Map<String, Object>> rows) {
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("n", rows.size());
        if (rows.isEmpty()) return b;
        for (int k : KS) {
            b.put("hitRate@" + k, mean(rows, "hit@" + k));
            b.put("recall@" + k, mean(rows, "recall@" + k));
            b.put("allEvidence@" + k, mean(rows, "allEvidence@" + k));
            b.put("precision@" + k, mean(rows, "precision@" + k));
        }
        b.put("mrr", mean(rows, "rr"));
        b.put("missRate@5", round(1.0 - (double) mean(rows, "hit@5")));
        b.put("contextRecall", mean(rows, "contextRecall"));
        b.put("contextAllEvidence", mean(rows, "contextAllEvidence"));
        b.put("partialEvidence@5", round(rows.stream().filter(r -> {
            double v = ((Number) r.get("recall@5")).doubleValue();
            return v > 0 && v < 1;
        }).count() / (double) rows.size()));
        b.put("wastedRatio@5", mean(rows, "wastedRatio@5"));
        b.put("contextCharsMean", mean(rows, "contextChars"));
        return b;
    }

    // ================================================================== answers

    private void runAnswers(String parsed, SourceText source, EvalDataset ds, Set<String> boundaryIds,
                            Map<String, Object> env) throws Exception {
        List<Strategy> strategies = selectStrategies(env("RAG_CHUNK_ANSWER_CONFIGS", BASELINE));
        int repeats = Integer.parseInt(env("RAG_CHUNK_REPEATS", "1"));
        String retriever = env("RAG_CHUNK_RETRIEVER", "vector");
        if (!Set.of("vector", "hybrid_rrf", "prod_hybrid").contains(retriever)) throw new IllegalArgumentException(retriever);
        env.put("retriever", retriever);
        ChatLanguageModel realChat = OpenAiChatModel.builder().apiKey(apiKey).modelName("gpt-4o-mini")
                .temperature(0.0).timeout(Duration.ofSeconds(30)).maxRetries(2).build();
        List<Map<String, Object>> summaries = new ArrayList<>();
        for (Strategy s : strategies) {
            EmbeddingStore<TextSegment> chroma = newStore("ans_" + s.id());
            String cid = retriever.equals("vector") ? s.id() : s.id() + "__" + retriever;
            TimingEmbedding qEmbedding = new TimingEmbedding(rawEmbedding); // 질문 임베딩은 실제 API 시간 측정
            HybridSearch.HybridSearchStore hybrid = retriever.equals("hybrid_rrf")
                    ? new HybridSearch.HybridSearchStore(chroma, () -> qEmbedding.lastText) : null;
            TimingStore store = new TimingStore(hybrid != null ? hybrid : chroma);
            List<ManualMetadata> manuals = new ArrayList<>();
            Company company = mock(Company.class);
            when(company.getId()).thenReturn(COMPANY);
            long i0 = System.nanoTime();
            String indexPath;
            if (s.id().equals(BASELINE)) {
                // 운영 업로드 경로 그대로 (ManualUploadService: 파싱 → recursive(500,100) → 메타데이터 → 임베딩 → 저장)
                ManualUploadService upload = EvalSupport.uploadService(cachingEmbedding, store, COMPANY, CATEGORY, manuals);
                upload.uploadAndIndexingManual(new MockMultipartFile("file", FILE_NAME, "text/plain",
                        Files.readAllBytes(EvalSupport.UPLOAD_FILE)), CATEGORY, COMPANY);
                indexPath = "ManualUploadService.uploadAndIndexingManual";
            } else {
                List<Chunk> chunks = s.split(parsed);
                List<TextSegment> segs = segments(chunks);
                store.addAll(cachingEmbedding.embedAll(segs).content(), segs);
                manuals.add(manual(company, "file-" + s.id()));
                indexPath = "direct index with production metadata";
            }
            long indexMs = (System.nanoTime() - i0) / 1_000_000;

            ManualCategory category = mock(ManualCategory.class);
            when(category.getId()).thenReturn(CATEGORY);
            ManualCategoryRepository categoryRepository = mock(ManualCategoryRepository.class);
            when(categoryRepository.findByIdAndCompanyIdAndIsActiveTrue(anyLong(), anyLong())).thenReturn(Optional.of(category));
            RecordingChatModel chat = new RecordingChatModel(realChat);
            ChatService chatService = new ChatService(chat, qEmbedding, store,
                    mock(ChatConversationRepository.class), mock(ChatMessageRepository.class),
                    categoryRepository, EvalSupport.manualRepository(manuals, company), new ObjectMapper(),
                    retriever.equals("prod_hybrid") ? productionHybrid(s.split(parsed)) : HybridRetrieval.vectorOnly());

            List<Map<String, Object>> runs = new ArrayList<>();
            for (int run = 1; run <= repeats; run++) {
                List<Map<String, Object>> rows = new ArrayList<>();
                for (Question q : ds.questions) {
                    chat.reset();
                    store.reset();
                    qEmbedding.reset();
                    if (hybrid != null) hybrid.reset();
                    long t0 = System.nanoTime();
                    ChatService.RagAnswer ans = chatService.answer(q.question(), COMPANY, CATEGORY);
                    long totalMs = (System.nanoTime() - t0) / 1_000_000;
                    Judgement j = EvalDataset.judge(q, ans.text());
                    String prompt = chat.lastPrompt == null ? "" : chat.lastPrompt;
                    double evidenceInPrompt = evidenceInText(q, prompt);
                    Map<String, Object> r = new LinkedHashMap<>();
                    r.put("run", run);
                    r.put("id", q.id());
                    r.put("split", q.split());
                    r.put("type", q.type());
                    r.put("answerable", q.answerable());
                    r.put("boundaryOnBaseline", boundaryIds.contains(q.id()));
                    r.put("question", q.question());
                    r.put("expectedAnswer", q.expectedAnswer());
                    r.put("answer", ans.text());
                    r.put("sources", ans.sources());
                    r.put("verdict", j.verdict().name());
                    r.put("reason", j.reason());
                    r.put("refused", j.refused());
                    r.put("clarified", j.clarified());
                    r.put("keyFactsMatched", j.groupsMatched());
                    r.put("keyFactsTotal", j.groupsTotal());
                    r.put("missingKeyFacts", j.missingGroups());
                    r.put("forbiddenHits", j.forbiddenHits());
                    r.put("hallucination", j.hallucination());
                    r.put("evidenceInContext", evidenceInPrompt);
                    r.put("firstCause", firstCause(q, j, evidenceInPrompt, chat.lastResponse != null));
                    r.put("totalMs", totalMs);
                    r.put("embeddingMs", qEmbedding.lastMs);
                    r.put("searchMs", store.searchMs);
                    r.put("llmMs", chat.lastMs);
                    r.put("llmCalled", chat.lastResponse != null);
                    if (chat.lastResponse != null && chat.lastResponse.tokenUsage() != null) {
                        r.put("inputTokens", chat.lastResponse.tokenUsage().inputTokenCount());
                        r.put("outputTokens", chat.lastResponse.tokenUsage().outputTokenCount());
                    }
                    r.put("contextChars", prompt.length());
                    r.put("retrieved", store.lastMatches.stream().limit(10).map(m -> Map.of(
                            "index", m.embedded().metadata().getString("index"),
                            "score", round(m.score()),
                            "preview", preview(m.embedded().text()))).toList());
                    if (hybrid != null) r.put("bm25Top10", hybrid.lastBm25.stream().limit(10).toList());
                    r.put("prompt", prompt);
                    rows.add(r);
                }
                EvalSupport.write(out.resolve("answers/" + cid + "-run" + run + ".json"), rows);
                runs.addAll(rows);
            }
            Map<String, Object> sum = aggregateAnswers(cid, runs, repeats);
            sum.put("indexMs", indexMs);
            sum.put("indexPath", indexPath);
            summaries.add(sum);
            dropStore(chroma);
        }
        env.put("finishedAt", Instant.now().toString());
        EvalSupport.write(out.resolve("answer-summary.json"), Map.of("environment", env, "configs", summaries));
        Files.writeString(out.resolve("answer-summary.md"), answerMarkdown(env, summaries));
    }

    private static String firstCause(Question q, Judgement j, double evidenceInContext, boolean llmCalled) {
        if (j.verdict() == EvalDataset.Verdict.PASS) return "-";
        if (!llmCalled) return "PIPELINE_ERROR_OR_NO_MATCH";
        if (!q.answerable()) return "GENERATION(answered unanswerable)";
        if (evidenceInContext < 1.0) return evidenceInContext == 0 ? "RETRIEVAL_MISS" : "RETRIEVAL_PARTIAL";
        return "GENERATION(evidence was in context)";
    }

    /** 프롬프트 안에 근거 인용이 온전히 들어 있는 비율 (공백 정규화 비교) */
    private static double evidenceInText(Question q, String text) {
        if (q.evidence().isEmpty()) return 0;
        String t = SourceText.normalize(text);
        long full = q.evidence().stream().filter(e -> t.contains(SourceText.normalize(e.quote()))).count();
        if (q.evidenceMode().equals("ANY")) return full > 0 ? 1.0 : 0.0;
        return round((double) full / q.evidence().size());
    }

    private Map<String, Object> aggregateAnswers(String id, List<Map<String, Object>> rows, int repeats) {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("config", id);
        s.put("repeats", repeats);
        for (String subset : List.of("all", "dev", "test")) {
            List<Map<String, Object>> sub = rows.stream()
                    .filter(r -> subset.equals("all") || subset.equals(r.get("split"))).toList();
            s.put(subset, answerBlock(sub));
        }
        s.put("boundary", answerBlock(rows.stream().filter(r -> (boolean) r.get("boundaryOnBaseline")).toList()));
        // 응답 시간: run1 첫 질문 = cold, 나머지 = warm
        List<Long> warmTotal = new ArrayList<>(), warmLlm = new ArrayList<>(), warmEmb = new ArrayList<>(), warmSearch = new ArrayList<>();
        Long cold = null;
        for (Map<String, Object> r : rows) {
            boolean isCold = cold == null;
            if (isCold) { cold = ((Number) r.get("totalMs")).longValue(); continue; }
            warmTotal.add(((Number) r.get("totalMs")).longValue());
            warmEmb.add(((Number) r.get("embeddingMs")).longValue());
            warmSearch.add(((Number) r.get("searchMs")).longValue());
            if ((boolean) r.get("llmCalled")) warmLlm.add(((Number) r.get("llmMs")).longValue());
        }
        Map<String, Object> lat = new LinkedHashMap<>();
        lat.put("coldFirstQuestionMs", cold);
        lat.put("warmN", warmTotal.size());
        lat.put("totalMean", round(warmTotal.stream().mapToLong(Long::longValue).average().orElse(0)));
        lat.put("totalMedian", percentile(warmTotal, 50));
        lat.put("totalP95", percentile(warmTotal, 95));
        lat.put("embeddingMedian", percentile(warmEmb, 50));
        lat.put("searchMedian", percentile(warmSearch, 50));
        lat.put("searchP95", percentile(warmSearch, 95));
        lat.put("llmMedian", percentile(warmLlm, 50));
        lat.put("llmP95", percentile(warmLlm, 95));
        s.put("latencyMs", lat);
        long in = rows.stream().mapToLong(r -> r.get("inputTokens") == null ? 0 : ((Number) r.get("inputTokens")).longValue()).sum();
        long outT = rows.stream().mapToLong(r -> r.get("outputTokens") == null ? 0 : ((Number) r.get("outputTokens")).longValue()).sum();
        long calls = rows.stream().filter(r -> (boolean) r.get("llmCalled")).count();
        s.put("llmCalls", calls);
        s.put("inputTokensTotal", in);
        s.put("outputTokensTotal", outT);
        s.put("inputTokensMean", calls == 0 ? 0 : round((double) in / calls));
        // 반복 실행 간 판정 일치율
        if (repeats > 1) {
            Map<String, Set<String>> verdicts = new HashMap<>();
            rows.forEach(r -> verdicts.computeIfAbsent((String) r.get("id"), k -> new HashSet<>()).add((String) r.get("verdict")));
            s.put("verdictStableRatio", round(verdicts.values().stream().filter(v -> v.size() == 1).count() / (double) verdicts.size()));
        }
        return s;
    }

    private static Map<String, Object> answerBlock(List<Map<String, Object>> rows) {
        Map<String, Object> b = new LinkedHashMap<>();
        List<Map<String, Object>> ans = rows.stream().filter(r -> (boolean) r.get("answerable")).toList();
        List<Map<String, Object>> un = rows.stream().filter(r -> !(boolean) r.get("answerable")).toList();
        b.put("nAnswerable", ans.size());
        b.put("nUnanswerable", un.size());
        if (!ans.isEmpty()) {
            b.put("accuracy(PASS)", ratio(ans, r -> "PASS".equals(r.get("verdict"))));
            b.put("partial", ratio(ans, r -> "PARTIAL".equals(r.get("verdict"))));
            b.put("fail", ratio(ans, r -> "FAIL".equals(r.get("verdict"))));
            long groups = ans.stream().mapToLong(r -> ((Number) r.get("keyFactsTotal")).longValue()).sum();
            long matched = ans.stream().mapToLong(r -> ((Number) r.get("keyFactsMatched")).longValue()).sum();
            b.put("keyFactMissingRate", groups == 0 ? 0 : round(1.0 - (double) matched / groups));
            b.put("falseRefusalRate", ratio(ans, r -> (boolean) r.get("refused")));
            List<Map<String, Object>> correct = ans.stream().filter(r -> !"FAIL".equals(r.get("verdict"))).toList();
            b.put("groundedCorrectRate", correct.isEmpty() ? 0 : ratio(correct, r -> ((Number) r.get("evidenceInContext")).doubleValue() >= 1.0));
            b.put("evidenceInContextRate", ratio(ans, r -> ((Number) r.get("evidenceInContext")).doubleValue() >= 1.0));
            b.put("citationRate", ratio(ans, r -> !((List<?>) r.get("sources")).isEmpty()));
        }
        b.put("hallucinationRate", rows.isEmpty() ? 0 : ratio(rows, r -> (boolean) r.get("hallucination")));
        if (!un.isEmpty()) b.put("correctRefusalRate", ratio(un, r -> "PASS".equals(r.get("verdict"))));
        return b;
    }

    // ================================================================== infra

    private List<Strategy> selectStrategies(String csv) {
        List<Strategy> all = ChunkingOfflineEvaluationTest.experimentStrategies();
        if (csv == null || csv.isBlank()) return all;
        Set<String> want = new LinkedHashSet<>(Arrays.asList(csv.split(",")));
        List<Strategy> out = all.stream().filter(s -> want.contains(s.id())).toList();
        if (out.size() != want.size()) throw new IllegalArgumentException("unknown config in " + csv);
        return out;
    }

    private static List<TextSegment> segments(List<Chunk> chunks) {
        List<TextSegment> segs = new ArrayList<>();
        for (Chunk c : chunks) {
            Metadata md = new Metadata();
            md.put("index", String.valueOf(c.index()));
            md.put("company_id", String.valueOf(COMPANY));
            md.put("category_id", String.valueOf(CATEGORY));
            md.put("file_id", String.valueOf(FILE_ID));
            segs.add(TextSegment.from(c.text(), md));
        }
        return segs;
    }

    private static ManualMetadata manual(Company company, String objectKey) {
        ManualMetadata m = ManualMetadata.builder()
                .company(company)
                .file(File.builder().id(FILE_ID).objectKey(objectKey).build())
                .fileName(FILE_NAME).filePath(objectKey).status("SUCCESS").isActive(true).build();
        EvalSupport.setField(m, "id", 1L);
        EvalSupport.setField(m, "createdAt", Instant.parse("2026-11-28T00:00:00Z"));
        return m;
    }

    /** ChatService.doAnswer 와 같은 검색 요청 */
    private static EmbeddingSearchRequest request(Embedding qv) {
        Filter f = metadataKey("company_id").isEqualTo(String.valueOf(COMPANY))
                .and(metadataKey("category_id").isEqualTo(String.valueOf(CATEGORY)))
                .and(metadataKey("file_id").isEqualTo(String.valueOf(FILE_ID)));
        return EmbeddingSearchRequest.builder().queryEmbedding(qv).maxResults(50).minScore(0.0).filter(f).build();
    }

    /**
     * 운영 하이브리드 경로: 운영 HybridRetrieval + KeywordSearchService 를 그대로 쓰고, manual_chunk 저장소만
     * 업로드 때 저장되는 것과 같은 청크(같은 분할 결과, 같은 file_id·index)를 돌려주는 가짜 객체로 대신한다.
     */
    private static HybridRetrieval productionHybrid(List<Chunk> chunks) {
        List<ManualChunk> rows = chunks.stream().map(c -> ManualChunk.builder().companyId(COMPANY).categoryId(CATEGORY)
                .fileId(FILE_ID).chunkIndex(c.index()).content(c.text()).build()).toList();
        ManualChunkRepository repo = mock(ManualChunkRepository.class);
        when(repo.findByCompanyIdAndFileIdInOrderByFileIdAscChunkIndexAsc(org.mockito.ArgumentMatchers.eq(COMPANY),
                org.mockito.ArgumentMatchers.argThat(ids -> ids != null && ids.contains(FILE_ID)))).thenReturn(rows);
        return new HybridRetrieval(HybridRetrieval.Mode.HYBRID, new KeywordSearchService(repo));
    }

    /** BM25 상위 50개를 EmbeddingMatch 로 (점수 = BM25 점수) */
    private static List<EmbeddingMatch<TextSegment>> bm25Matches(HybridSearch.Bm25Index bm25, String question,
                                                                 List<TextSegment> segs, List<Embedding> vecs) {
        List<EmbeddingMatch<TextSegment>> out = new ArrayList<>();
        for (int d : bm25.search(question, HybridSearch.CANDIDATES, i -> true)) {
            out.add(new EmbeddingMatch<>(bm25.scoreOf(question, d), String.valueOf(d), vecs.get(d), segs.get(d)));
        }
        return out;
    }

    /** 벡터 결과와 BM25 결과를 RRF 로 결합 (HybridSearchStore 와 같은 규칙) */
    private static List<EmbeddingMatch<TextSegment>> hybridMatches(List<EmbeddingMatch<TextSegment>> vector,
                                                                   List<EmbeddingMatch<TextSegment>> bm25) {
        Map<String, EmbeddingMatch<TextSegment>> byKey = new HashMap<>();
        List<String> v = new ArrayList<>(), b = new ArrayList<>();
        for (EmbeddingMatch<TextSegment> m : vector) { String k = HybridSearch.HybridSearchStore.key(m.embedded()); v.add(k); byKey.putIfAbsent(k, m); }
        for (EmbeddingMatch<TextSegment> m : bm25) { String k = HybridSearch.HybridSearchStore.key(m.embedded()); b.add(k); byKey.putIfAbsent(k, m); }
        List<EmbeddingMatch<TextSegment>> out = new ArrayList<>();
        for (Map.Entry<String, Double> e : HybridSearch.rrf(List.of(v, b))) {
            if (out.size() >= HybridSearch.CANDIDATES) break;
            EmbeddingMatch<TextSegment> m = byKey.get(e.getKey());
            out.add(new EmbeddingMatch<>(e.getValue(), e.getKey(), m.embedding(), m.embedded()));
        }
        return out;
    }

    /** ManualContextBuilder.selectTopDistinct 와 같은 규칙(공백 정규화 텍스트 중복 제거) */
    private static List<EmbeddingMatch<TextSegment>> topDistinct(List<EmbeddingMatch<TextSegment>> matches, int k) {
        Set<String> seen = new HashSet<>();
        List<EmbeddingMatch<TextSegment>> out = new ArrayList<>();
        for (EmbeddingMatch<TextSegment> m : matches) {
            if (out.size() >= k) break;
            if (seen.add(SourceText.normalize(m.embedded().text()))) out.add(m);
        }
        return out;
    }

    private EmbeddingStore<TextSegment> newStore(String configId) {
        if (!chromaAvailable) return new InMemoryEmbeddingStore<>();
        String name = ("cev_" + configId + "_" + Long.toString(System.currentTimeMillis(), 36)).replaceAll("[^A-Za-z0-9_-]", "_");
        return ChromaEmbeddingStore.builder().baseUrl(chromaUrl).collectionName(name).timeout(Duration.ofSeconds(30)).build();
    }

    private void dropStore(EmbeddingStore<TextSegment> store) {
        try {
            store.removeAll();
        } catch (Exception ignored) {
            // 컬렉션 정리 실패는 결과에 영향 없음 (컬렉션 이름이 실행마다 다름)
        }
    }

    private static Set<String> boundaryQuestions(EvalDataset ds, List<Span> baselineSpans) {
        Set<String> ids = new TreeSet<>();
        for (Question q : ds.questions) {
            for (Evidence e : q.evidence()) {
                boolean whole = baselineSpans.stream().anyMatch(s -> s.located() && s.start() <= e.span().start() && s.end() >= e.span().end());
                boolean cut = baselineSpans.stream().anyMatch(s -> s.overlap(e.span()) > 0
                        && !(s.start() <= e.span().start() && s.end() >= e.span().end()));
                if (!whole || cut) ids.add(q.id());
            }
        }
        return ids;
    }

    private static boolean ping(String url) {
        try {
            HttpURLConnection c = (HttpURLConnection) URI.create(url).toURL().openConnection();
            c.setConnectTimeout(2000);
            c.setReadTimeout(2000);
            return c.getResponseCode() == 200;
        } catch (Exception e) {
            return false;
        }
    }

    private static String loadApiKey() throws Exception {
        String env = System.getenv("OPENAI_API_KEY");
        if (env != null && !env.isBlank()) return env;
        Path dotenv = Path.of(".env");
        if (Files.exists(dotenv)) {
            for (String line : Files.readAllLines(dotenv, StandardCharsets.UTF_8)) {
                if (line.startsWith("OPENAI_API_KEY=")) return line.substring("OPENAI_API_KEY=".length()).trim();
            }
        }
        throw new IllegalStateException("OPENAI_API_KEY not set");
    }

    private static String env(String k, String def) {
        String v = System.getenv(k);
        return v == null || v.isBlank() ? def : v;
    }

    private static String preview(String s) {
        String t = s.replace("\n", " ⏎ ");
        return t.length() > 160 ? t.substring(0, 160) + "…" : t;
    }

    static double round(double v) {
        return Math.round(v * 10000.0) / 10000.0;
    }

    private static double mean(List<Map<String, Object>> rows, String key) {
        return round(rows.stream().mapToDouble(r -> {
            Object v = r.get(key);
            if (v instanceof Boolean b) return b ? 1 : 0;
            return v == null ? 0 : ((Number) v).doubleValue();
        }).average().orElse(0));
    }

    private static double ratio(List<Map<String, Object>> rows, java.util.function.Predicate<Map<String, Object>> p) {
        return rows.isEmpty() ? 0 : round(rows.stream().filter(p).count() / (double) rows.size());
    }

    private static long percentile(List<Long> v, int p) {
        if (v.isEmpty()) return 0;
        List<Long> s = new ArrayList<>(v);
        Collections.sort(s);
        int idx = (int) Math.ceil(p / 100.0 * s.size()) - 1;
        return s.get(Math.max(0, Math.min(s.size() - 1, idx)));
    }

    // ------------------------------------------------------------------ markdown

    @SuppressWarnings("unchecked")
    private static String retrievalMarkdown(Map<String, Object> env, List<Map<String, Object>> sums) {
        StringBuilder sb = new StringBuilder("# 검색 품질 비교 (임베딩만 사용, LLM 미호출)\n\n");
        env.forEach((k, v) -> sb.append("- ").append(k).append(": ").append(v).append('\n'));
        for (String subset : List.of("all", "dev", "test", "boundary", "paraphrase", "composite", "table")) {
            sb.append("\n## ").append(subset).append("\n\n| 설정 | 청크 | n | Hit@1 | Hit@5 | Recall@5 | 전체근거@5 | P@5 | MRR | 컨텍스트 Recall | 컨텍스트 전체근거 | 부분근거@5 | 불필요@5 | 컨텍스트 글자 |\n|---|---|---|---|---|---|---|---|---|---|---|---|---|---|\n");
            for (Map<String, Object> s : sums) {
                Map<String, Object> b = (Map<String, Object>) s.get(subset);
                if (b == null || ((Number) b.get("n")).intValue() == 0) continue;
                sb.append("| ").append(s.get("config")).append(" | ").append(s.get("chunkCount")).append(" | ").append(b.get("n"))
                        .append(" | ").append(b.get("hitRate@1")).append(" | ").append(b.get("hitRate@5"))
                        .append(" | ").append(b.get("recall@5")).append(" | ").append(b.get("allEvidence@5"))
                        .append(" | ").append(b.get("precision@5")).append(" | ").append(b.get("mrr"))
                        .append(" | ").append(b.get("contextRecall")).append(" | ").append(b.get("contextAllEvidence"))
                        .append(" | ").append(b.get("partialEvidence@5")).append(" | ").append(b.get("wastedRatio@5"))
                        .append(" | ").append(b.get("contextCharsMean")).append(" |\n");
            }
        }
        sb.append("\n## 답변 불가 질문 점수 분리도\n\n| 설정 | 답변 가능 top1 평균 | 답변 가능 top1 최소 | 답변 불가 top1 평균 | 답변 불가 top1 최대 | 검색 ms 평균 | 검색 ms P95 |\n|---|---|---|---|---|---|---|\n");
        for (Map<String, Object> s : sums) {
            sb.append("| ").append(s.get("config")).append(" | ").append(s.get("answerableTop1ScoreMean"))
                    .append(" | ").append(s.get("answerableTop1ScoreMin"))
                    .append(" | ").append(s.get("unanswerableTop1ScoreMean"))
                    .append(" | ").append(s.get("unanswerableTop1ScoreMax"))
                    .append(" | ").append(s.get("searchMsMean")).append(" | ").append(s.get("searchMsP95")).append(" |\n");
        }
        return sb.toString();
    }

    @SuppressWarnings("unchecked")
    private static String answerMarkdown(Map<String, Object> env, List<Map<String, Object>> sums) {
        StringBuilder sb = new StringBuilder("# 최종 답변 품질 (운영 ChatService + gpt-4o-mini)\n\n");
        env.forEach((k, v) -> sb.append("- ").append(k).append(": ").append(v).append('\n'));
        for (String subset : List.of("all", "dev", "test", "boundary")) {
            sb.append("\n## ").append(subset).append("\n\n| 설정 | 정확도 | 부분 | 실패 | 핵심정보 누락 | 잘못된 거부 | 근거 기반 정답 | 근거 컨텍스트 포함 | 출처 표기 | 환각 | 올바른 거부 |\n|---|---|---|---|---|---|---|---|---|---|---|\n");
            for (Map<String, Object> s : sums) {
                Map<String, Object> b = (Map<String, Object>) s.get(subset);
                sb.append("| ").append(s.get("config"))
                        .append(" | ").append(b.get("accuracy(PASS)")).append(" | ").append(b.get("partial"))
                        .append(" | ").append(b.get("fail")).append(" | ").append(b.get("keyFactMissingRate"))
                        .append(" | ").append(b.get("falseRefusalRate")).append(" | ").append(b.get("groundedCorrectRate"))
                        .append(" | ").append(b.get("evidenceInContextRate")).append(" | ").append(b.get("citationRate"))
                        .append(" | ").append(b.get("hallucinationRate")).append(" | ").append(b.get("correctRefusalRate"))
                        .append(" |\n");
            }
        }
        sb.append("\n## 응답 시간·토큰\n\n| 설정 | 반복 | cold 첫 질문 ms | warm n | 평균 | 중앙값 | P95 | 임베딩 중앙값 | 검색 중앙값 | LLM 중앙값 | LLM P95 | 입력 토큰 평균 | 출력 토큰 합 | 판정 일치율 |\n|---|---|---|---|---|---|---|---|---|---|---|---|---|---|\n");
        for (Map<String, Object> s : sums) {
            Map<String, Object> l = (Map<String, Object>) s.get("latencyMs");
            sb.append("| ").append(s.get("config")).append(" | ").append(s.get("repeats"))
                    .append(" | ").append(l.get("coldFirstQuestionMs")).append(" | ").append(l.get("warmN"))
                    .append(" | ").append(l.get("totalMean")).append(" | ").append(l.get("totalMedian"))
                    .append(" | ").append(l.get("totalP95")).append(" | ").append(l.get("embeddingMedian"))
                    .append(" | ").append(l.get("searchMedian")).append(" | ").append(l.get("llmMedian"))
                    .append(" | ").append(l.get("llmP95")).append(" | ").append(s.get("inputTokensMean"))
                    .append(" | ").append(s.get("outputTokensTotal")).append(" | ").append(s.getOrDefault("verdictStableRatio", "-"))
                    .append(" |\n");
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------ wrappers

    static final class RecordingChatModel implements ChatLanguageModel {
        private final ChatLanguageModel delegate;
        String lastPrompt;
        Response<AiMessage> lastResponse;
        long lastMs;

        RecordingChatModel(ChatLanguageModel delegate) {
            this.delegate = delegate;
        }

        void reset() {
            lastPrompt = null;
            lastResponse = null;
            lastMs = 0;
        }

        @Override
        public Response<AiMessage> generate(List<ChatMessage> messages) {
            for (ChatMessage m : messages) if (m instanceof UserMessage u) lastPrompt = u.singleText();
            long t0 = System.nanoTime();
            lastResponse = delegate.generate(messages);
            lastMs = (System.nanoTime() - t0) / 1_000_000;
            return lastResponse;
        }
    }

    static final class TimingEmbedding implements EmbeddingModel {
        private final EmbeddingModel delegate;
        long lastMs;
        volatile String lastText;

        TimingEmbedding(EmbeddingModel delegate) {
            this.delegate = delegate;
        }

        void reset() {
            lastMs = 0;
            lastText = null;
        }

        @Override
        public Response<List<Embedding>> embedAll(List<TextSegment> segments) {
            if (segments.size() == 1) lastText = segments.get(0).text();
            long t0 = System.nanoTime();
            Response<List<Embedding>> r = delegate.embedAll(segments);
            lastMs += (System.nanoTime() - t0) / 1_000_000;
            return r;
        }
    }

    /** 검색 시간(첫 검색 = 후보 50개)과 결과를 기록하는 래퍼 */
    static final class TimingStore implements EmbeddingStore<TextSegment> {
        private final EmbeddingStore<TextSegment> delegate;
        long searchMs;
        List<EmbeddingMatch<TextSegment>> lastMatches = List.of();
        private boolean first = true;

        TimingStore(EmbeddingStore<TextSegment> delegate) {
            this.delegate = delegate;
        }

        void reset() {
            searchMs = 0;
            lastMatches = List.of();
            first = true;
        }

        @Override public String add(Embedding embedding) { return delegate.add(embedding); }
        @Override public void add(String id, Embedding embedding) { delegate.add(id, embedding); }
        @Override public String add(Embedding embedding, TextSegment segment) { return delegate.add(embedding, segment); }
        @Override public List<String> addAll(List<Embedding> embeddings) { return delegate.addAll(embeddings); }
        @Override public List<String> addAll(List<Embedding> embeddings, List<TextSegment> segments) {
            return delegate.addAll(embeddings, segments);
        }
        @Override public void removeAll(Filter filter) { delegate.removeAll(filter); }
        @Override public void removeAll(Collection<String> ids) { delegate.removeAll(ids); }
        @Override public void removeAll() { delegate.removeAll(); }

        @Override
        public EmbeddingSearchResult<TextSegment> search(EmbeddingSearchRequest request) {
            long t0 = System.nanoTime();
            EmbeddingSearchResult<TextSegment> r = delegate.search(request);
            long ms = (System.nanoTime() - t0) / 1_000_000;
            if (first) {
                searchMs = ms;
                lastMatches = r.matches();
                first = false;
            }
            return r;
        }
    }
}
