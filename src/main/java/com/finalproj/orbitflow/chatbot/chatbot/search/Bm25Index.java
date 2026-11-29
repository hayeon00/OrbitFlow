package com.finalproj.orbitflow.chatbot.chatbot.search;

import java.util.*;
import java.util.function.IntPredicate;

/**
 * Okapi BM25 키워드 색인 (k1 = 1.2, b = 0.75). 문서는 {@link KoreanBigramTokenizer} 로 토큰화한다.
 *
 * <p>값은 docs/rag-chunking-eval/05-hybrid-search-plan.md 에서 평가 전에 고정했다. 바꾸면 평가를 다시 해야 한다.
 * 만든 뒤에는 바뀌지 않으므로 여러 스레드가 함께 검색해도 안전하다.</p>
 *
 * @author : rlagkdus
 * @filename : Bm25Index
 * @since : 2026. 11. 29.
 */
public final class Bm25Index {

    public static final double K1 = 1.2;
    public static final double B = 0.75;

    private final List<Map<String, Integer>> tf = new ArrayList<>();
    private final int[] len;
    private final Map<String, Integer> df = new HashMap<>();
    private final double avgLen;

    public Bm25Index(List<String> docs) {
        len = new int[docs.size()];
        long total = 0;
        for (int d = 0; d < docs.size(); d++) {
            Map<String, Integer> m = new HashMap<>();
            List<String> toks = KoreanBigramTokenizer.tokens(docs.get(d));
            for (String t : toks) m.merge(t, 1, Integer::sum);
            m.keySet().forEach(t -> df.merge(t, 1, Integer::sum));
            tf.add(m);
            len[d] = toks.size();
            total += toks.size();
        }
        avgLen = docs.isEmpty() ? 0 : (double) total / docs.size();
    }

    public int size() {
        return tf.size();
    }

    /** 질문 토큰 목록에 대한 문서 d 의 BM25 점수. 질문 안에서 반복된 토큰은 한 번만 센다. */
    public double score(List<String> query, int d) {
        int n = tf.size();
        double s = 0;
        Map<String, Integer> m = tf.get(d);
        for (String q : new LinkedHashSet<>(query)) {
            Integer f = m.get(q);
            if (f == null) continue;
            int dfq = df.get(q);
            double idf = Math.log(1 + (n - dfq + 0.5) / (dfq + 0.5));
            s += idf * (f * (K1 + 1)) / (f + K1 * (1 - B + B * len[d] / avgLen));
        }
        return s;
    }

    public double score(String query, int d) {
        return score(KoreanBigramTokenizer.tokens(query), d);
    }

    /** 허용된 문서 중 점수 > 0 인 상위 k개 문서 번호. 동점이면 문서 번호 순. */
    public List<Integer> search(String query, int k, IntPredicate allowed) {
        List<String> q = KoreanBigramTokenizer.tokens(query);
        List<double[]> scored = new ArrayList<>();
        for (int d = 0; d < tf.size(); d++) {
            if (!allowed.test(d)) continue;
            double s = score(q, d);
            if (s > 0) scored.add(new double[]{d, s});
        }
        scored.sort((a, b) -> a[1] != b[1] ? Double.compare(b[1], a[1]) : Double.compare(a[0], b[0]));
        return scored.stream().limit(k).map(a -> (int) a[0]).toList();
    }

    public List<Integer> search(String query, int k) {
        return search(query, k, d -> true);
    }
}
