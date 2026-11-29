package com.finalproj.orbitflow.chatbot.chatbot.search;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reciprocal Rank Fusion. 점수 단위가 다른 순위 목록(벡터 유사도, BM25)을 순위만으로 합친다.
 *
 * <p>항목 점수 = Σ 1 / (K + 순위). 같은 가중치. 동점이면 먼저 들어온 목록(벡터)의 순서를 유지한다.
 * 값은 docs/rag-chunking-eval/05-hybrid-search-plan.md 에서 평가 전에 고정했다.</p>
 *
 * @author : rlagkdus
 * @filename : RrfFusion
 * @since : 2026. 11. 29.
 */
public final class RrfFusion {

    public static final int K = 60;

    private RrfFusion() {
    }

    public static <T> List<Map.Entry<T, Double>> fuse(List<List<T>> rankings) {
        Map<T, Double> score = new LinkedHashMap<>();
        for (List<T> r : rankings) {
            for (int i = 0; i < r.size(); i++) {
                score.merge(r.get(i), 1.0 / (K + i + 1), Double::sum);
            }
        }
        List<Map.Entry<T, Double>> out = new ArrayList<>(score.entrySet());
        out.sort((a, b) -> Double.compare(b.getValue(), a.getValue())); // 안정 정렬
        return out;
    }
}
