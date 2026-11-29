package com.finalproj.orbitflow.chatbot.eval.chunking;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import dev.langchain4j.model.output.TokenUsage;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 텍스트 SHA-256 기준 디스크 캐시. 같은 청크 텍스트를 설정마다 다시 임베딩하지 않아 API 비용을 줄인다.
 * 캐시된 벡터는 같은 모델이 같은 텍스트에 반환한 값 그대로이므로 검색 결과를 바꾸지 않는다.
 * 실제 API 호출 시간·토큰은 별도로 집계한다(캐시 적중분은 시간 측정에서 제외).
 */
final class CachingEmbeddingModel implements EmbeddingModel {

    private final EmbeddingModel delegate;
    private final Path dir;
    final AtomicLong apiCalls = new AtomicLong();
    final AtomicLong apiTexts = new AtomicLong();
    final AtomicLong apiMs = new AtomicLong();
    final AtomicLong apiTokens = new AtomicLong();
    final AtomicLong cacheHits = new AtomicLong();

    CachingEmbeddingModel(EmbeddingModel delegate, Path dir) throws IOException {
        this.delegate = delegate;
        this.dir = dir;
        Files.createDirectories(dir);
    }

    @Override
    public Response<List<Embedding>> embedAll(List<TextSegment> segments) {
        Embedding[] out = new Embedding[segments.size()];
        List<Integer> missIdx = new ArrayList<>();
        List<TextSegment> miss = new ArrayList<>();
        for (int i = 0; i < segments.size(); i++) {
            Embedding cached = load(segments.get(i).text());
            if (cached != null) {
                out[i] = cached;
                cacheHits.incrementAndGet();
            } else {
                missIdx.add(i);
                miss.add(segments.get(i));
            }
        }
        // OpenAI 요청 크기 제한을 피하려고 64개씩 나눠 호출
        for (int from = 0; from < miss.size(); from += 64) {
            List<TextSegment> batch = miss.subList(from, Math.min(miss.size(), from + 64));
            long t0 = System.nanoTime();
            Response<List<Embedding>> r = delegate.embedAll(batch);
            apiMs.addAndGet((System.nanoTime() - t0) / 1_000_000);
            apiCalls.incrementAndGet();
            apiTexts.addAndGet(batch.size());
            TokenUsage u = r.tokenUsage();
            if (u != null && u.inputTokenCount() != null) apiTokens.addAndGet(u.inputTokenCount());
            for (int j = 0; j < batch.size(); j++) {
                Embedding e = r.content().get(j);
                out[missIdx.get(from + j)] = e;
                save(batch.get(j).text(), e);
            }
        }
        return Response.from(List.of(out));
    }

    private Path file(String text) {
        try {
            return dir.resolve(EvalSupport.sha256("text-embedding-3-small\n" + text) + ".bin");
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private Embedding load(String text) {
        Path f = file(text);
        if (!Files.exists(f)) return null;
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(f)))) {
            int n = in.readInt();
            float[] v = new float[n];
            for (int i = 0; i < n; i++) v[i] = in.readFloat();
            return Embedding.from(v);
        } catch (IOException e) {
            return null;
        }
    }

    private void save(String text, Embedding e) {
        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(file(text))))) {
            float[] v = e.vector();
            out.writeInt(v.length);
            for (float x : v) out.writeFloat(x);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }
}
