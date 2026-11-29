package com.finalproj.orbitflow.chatbot.chatbot.search;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 키워드 검색용 문자 2-gram 토큰화.
 *
 * <p>형태소 분석기 없이 조사가 붙은 한국어를 비교하기 위해, 단어를 연속된 두 글자 조각으로 나눈다.
 * 예: "오전반차는" → 오전, 전반, 반차, 차는. 1글자 단어는 그대로 쓴다.
 * 소문자로 바꾸고 글자·숫자·소수점 외의 문자로 단어를 나눈다.</p>
 *
 * <p>규칙은 docs/rag-chunking-eval/05-hybrid-search-plan.md 에서 평가 전에 고정했다. 바꾸면 평가를 다시 해야 한다.</p>
 *
 * @author : rlagkdus
 * @filename : KoreanBigramTokenizer
 * @since : 2026. 11. 29.
 */
public final class KoreanBigramTokenizer {

    private KoreanBigramTokenizer() {
    }

    public static List<String> tokens(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) return out;
        for (String w : text.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}.]+")) {
            String t = w.replaceAll("^\\.+|\\.+$", "");
            if (t.isEmpty()) continue;
            if (t.length() == 1) {
                out.add(t);
                continue;
            }
            for (int i = 0; i + 2 <= t.length(); i++) {
                out.add(t.substring(i, i + 2));
            }
        }
        return out;
    }
}
