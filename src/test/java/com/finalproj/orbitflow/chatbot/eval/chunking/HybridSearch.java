package com.finalproj.orbitflow.chatbot.eval.chunking;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import dev.langchain4j.store.embedding.EmbeddingSearchRequest;
import dev.langchain4j.store.embedding.EmbeddingSearchResult;
import dev.langchain4j.store.embedding.EmbeddingStore;
import dev.langchain4j.store.embedding.filter.Filter;

import com.finalproj.orbitflow.chatbot.chatbot.search.KoreanBigramTokenizer;
import com.finalproj.orbitflow.chatbot.chatbot.search.RrfFusion;

import java.util.*;
import java.util.function.Supplier;

/**
 * 하이브리드 검색(벡터 + BM25, RRF 결합) 평가 도구. 설계값은 05-hybrid-search-plan.md 에 실행 전 고정.
 * 토큰화·BM25·RRF 는 운영 패키지(chatbot.chatbot.search)의 클래스를 그대로 호출해 평가와 운영 로직이 어긋나지 않게 한다.
 * 아래 HybridSearchStore 는 운영 ChatService 앞에 끼우는 평가용 저장소 래퍼다.
 */
final class HybridSearch {

    static final double K1 = com.finalproj.orbitflow.chatbot.chatbot.search.Bm25Index.K1;
    static final double B = com.finalproj.orbitflow.chatbot.chatbot.search.Bm25Index.B;
    static final int RRF_K = RrfFusion.K;
    static final int CANDIDATES = 50;

    private HybridSearch() {
    }

    /** 운영 {@link KoreanBigramTokenizer} 를 그대로 쓴다 (평가 로직 = 운영 로직). */
    static List<String> tokens(String text) {
        return KoreanBigramTokenizer.tokens(text);
    }

    /** 운영 {@link Bm25Index} 를 그대로 쓴다. */
    static final class Bm25Index {
        private final com.finalproj.orbitflow.chatbot.chatbot.search.Bm25Index delegate;

        Bm25Index(List<String> docs) {
            delegate = new com.finalproj.orbitflow.chatbot.chatbot.search.Bm25Index(docs);
        }

        List<Integer> search(String query, int k, java.util.function.IntPredicate allowed) {
            return delegate.search(query, k, allowed);
        }

        double scoreOf(String query, int d) {
            return delegate.score(query, d);
        }
    }

    /** 운영 {@link RrfFusion} 를 그대로 쓴다. */
    static <K> List<Map.Entry<K, Double>> rrf(List<List<K>> rankings) {
        return RrfFusion.fuse(rankings);
    }

    /**
     * 운영 ChatService 앞에 끼우는 저장소 래퍼. 질문마다 첫 검색(후보 50개 검색)만 하이브리드 순서로 바꾸고,
     * 두 번째 검색(앞뒤 청크 조회)과 저장은 그대로 위임한다. 질문 원문은 임베딩 래퍼에서 받아 온다.
     */
    static final class HybridSearchStore implements EmbeddingStore<TextSegment> {
        private final EmbeddingStore<TextSegment> delegate;
        private final Supplier<String> question;
        private final List<TextSegment> segments = new ArrayList<>();
        private final List<Embedding> vectors = new ArrayList<>();
        private Bm25Index index;
        private boolean first = true;
        List<Integer> lastBm25 = List.of();

        HybridSearchStore(EmbeddingStore<TextSegment> delegate, Supplier<String> question) {
            this.delegate = delegate;
            this.question = question;
        }

        void reset() {
            first = true;
            lastBm25 = List.of();
        }

        private void remember(List<Embedding> e, List<TextSegment> s) {
            vectors.addAll(e);
            segments.addAll(s);
            index = null;
        }

        @Override public String add(Embedding embedding) { return delegate.add(embedding); }
        @Override public void add(String id, Embedding embedding) { delegate.add(id, embedding); }
        @Override public String add(Embedding embedding, TextSegment segment) {
            remember(List.of(embedding), List.of(segment));
            return delegate.add(embedding, segment);
        }
        @Override public List<String> addAll(List<Embedding> embeddings) { return delegate.addAll(embeddings); }
        @Override public List<String> addAll(List<Embedding> embeddings, List<TextSegment> segs) {
            remember(embeddings, segs);
            return delegate.addAll(embeddings, segs);
        }
        @Override public void removeAll(Filter filter) { delegate.removeAll(filter); }
        @Override public void removeAll(Collection<String> ids) { delegate.removeAll(ids); }
        @Override public void removeAll() { delegate.removeAll(); }

        @Override
        public EmbeddingSearchResult<TextSegment> search(EmbeddingSearchRequest request) {
            EmbeddingSearchResult<TextSegment> vector = delegate.search(request);
            if (!first) return vector;
            first = false;
            String q = question.get();
            if (q == null || q.isBlank()) throw new IllegalStateException("question text not captured");
            if (index == null) index = new Bm25Index(segments.stream().map(TextSegment::text).toList());
            Filter f = request.filter();
            List<Integer> bm25 = index.search(q, request.maxResults(),
                    d -> f == null || f.test(segments.get(d).metadata()));
            lastBm25 = bm25;
            return new EmbeddingSearchResult<>(fuse(vector.matches(), bm25, request.maxResults()));
        }

        /** 벡터 결과와 BM25 결과를 RRF로 합친다. 청크는 (file_id, index) 로 식별 */
        private List<EmbeddingMatch<TextSegment>> fuse(List<EmbeddingMatch<TextSegment>> vector, List<Integer> bm25, int k) {
            Map<String, TextSegment> seg = new HashMap<>();
            Map<String, Embedding> emb = new HashMap<>();
            List<String> vKeys = new ArrayList<>();
            for (EmbeddingMatch<TextSegment> m : vector) {
                String key = key(m.embedded());
                vKeys.add(key);
                seg.put(key, m.embedded());
                if (m.embedding() != null) emb.put(key, m.embedding());
            }
            List<String> bKeys = new ArrayList<>();
            for (int d : bm25) {
                String key = key(segments.get(d));
                bKeys.add(key);
                seg.putIfAbsent(key, segments.get(d));
                emb.putIfAbsent(key, vectors.get(d));
            }
            List<EmbeddingMatch<TextSegment>> out = new ArrayList<>();
            for (Map.Entry<String, Double> e : rrf(List.of(vKeys, bKeys))) {
                if (out.size() >= k) break;
                out.add(new EmbeddingMatch<>(e.getValue(), e.getKey(), emb.get(e.getKey()), seg.get(e.getKey())));
            }
            return out;
        }

        static String key(TextSegment s) {
            return s.metadata().getString("file_id") + ":" + s.metadata().getString("index");
        }
    }
}
