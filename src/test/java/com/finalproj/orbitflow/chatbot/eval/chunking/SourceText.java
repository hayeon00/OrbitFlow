package com.finalproj.orbitflow.chatbot.eval.chunking;

import java.util.ArrayList;
import java.util.List;

/**
 * 원본 매뉴얼 텍스트를 공백 정규화한 좌표계.
 *
 * <p>청킹 전략마다 결합 구분자(\n\n, \n, 공백)가 달라 청크 텍스트가 원문과 공백만 다를 수 있다.
 * 모든 위치 계산(청크 위치, 정답 근거 범위)은 "연속 공백 → 공백 1개"로 정규화한 텍스트의
 * 문자 오프셋으로 통일해, 특정 청크 ID 가 아니라 원문 텍스트 범위로 정답을 관리한다.</p>
 */
public final class SourceText {

    private final String normalized;

    public SourceText(String raw) {
        this.normalized = normalize(raw);
    }

    public static String normalize(String s) {
        return s == null ? "" : s.replaceAll("\\s+", " ").trim();
    }

    public String text() {
        return normalized;
    }

    public int length() {
        return normalized.length();
    }

    /** 정규화된 quote 의 모든 출현 위치. */
    public List<Integer> occurrences(String quote) {
        String q = normalize(quote);
        List<Integer> out = new ArrayList<>();
        if (q.isEmpty()) return out;
        int from = 0;
        while (true) {
            int idx = normalized.indexOf(q, from);
            if (idx < 0) break;
            out.add(idx);
            from = idx + 1;
        }
        return out;
    }

    /**
     * 청크 목록을 순서대로 원문에 배치한다. 이전 청크 시작 위치 이후에서 찾으므로
     * 같은 문구가 여러 번 나와도 문서 순서를 따른다. 찾지 못하면 start=-1.
     */
    public List<Span> locate(List<String> bodies) {
        List<Span> spans = new ArrayList<>();
        int searchFrom = 0;
        for (String body : bodies) {
            String b = normalize(body);
            int idx = b.isEmpty() ? -1 : normalized.indexOf(b, searchFrom);
            if (idx < 0 && !b.isEmpty()) {
                // 하위 분할기가 공백을 다르게 결합한 경우를 대비해 전체 범위에서 재시도
                idx = normalized.indexOf(b);
            }
            if (idx < 0) {
                spans.add(new Span(-1, -1));
            } else {
                spans.add(new Span(idx, idx + b.length()));
                searchFrom = idx + 1;
            }
        }
        return spans;
    }

    public record Span(int start, int end) {
        public boolean located() {
            return start >= 0;
        }

        public int length() {
            return Math.max(0, end - start);
        }

        public int overlap(Span o) {
            if (!located() || !o.located()) return 0;
            return Math.max(0, Math.min(end, o.end) - Math.max(start, o.start));
        }
    }

    /** spans 의 합집합이 target 을 몇 글자 덮는지. */
    public static int coveredChars(Span target, List<Span> spans) {
        if (!target.located()) return 0;
        boolean[] mark = new boolean[target.length()];
        for (Span s : spans) {
            if (!s.located()) continue;
            int from = Math.max(target.start(), s.start());
            int to = Math.min(target.end(), s.end());
            for (int i = from; i < to; i++) mark[i - target.start()] = true;
        }
        int n = 0;
        for (boolean m : mark) if (m) n++;
        return n;
    }
}
