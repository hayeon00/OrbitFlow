package com.finalproj.orbitflow.chatbot.eval.chunking;

import com.fasterxml.jackson.databind.JsonNode;
import com.finalproj.orbitflow.chatbot.eval.chunking.SourceText.Span;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** questions.json 로더와 답변 판정 규칙. 판정 규칙은 실험 전에 고정한다. */
final class EvalDataset {

    record Evidence(String section, String quote, Span span) {
    }

    record Question(String id, String split, String feature, String type, String difficulty, String question,
                    boolean answerable, String expectedAnswer, List<String> keyFacts, List<Evidence> evidence,
                    String evidenceMode, List<List<String>> mustInclude, List<String> forbidden,
                    List<List<String>> acceptAlso) {
    }

    final String version;
    final String manualSha256;
    final List<Question> questions = new ArrayList<>();

    EvalDataset(SourceText source) throws Exception {
        this(source, EvalSupport.DATASET);
    }

    EvalDataset(SourceText source, java.nio.file.Path path) throws Exception {
        JsonNode root = EvalSupport.JSON.readTree(Files.readString(path));
        version = root.get("version").asText();
        manualSha256 = root.get("manualSha256").asText();
        for (JsonNode q : root.get("questions")) {
            List<Evidence> ev = new ArrayList<>();
            for (JsonNode e : q.get("evidence")) {
                String quote = e.get("quote").asText();
                List<Integer> occ = source.occurrences(quote);
                if (occ.size() != 1) {
                    throw new IllegalStateException(q.get("id").asText() + " quote occurs " + occ.size() + "x: " + quote);
                }
                int s = occ.get(0);
                ev.add(new Evidence(e.get("section").asText(), quote,
                        new Span(s, s + SourceText.normalize(quote).length())));
            }
            questions.add(new Question(
                    q.get("id").asText(), q.get("split").asText(), q.get("feature").asText(),
                    q.get("type").asText(), q.get("difficulty").asText(), q.get("question").asText(),
                    q.get("answerable").asBoolean(), q.get("expectedAnswer").asText(),
                    strings(q.get("keyFacts")), ev, q.get("evidenceMode").asText(),
                    groups(q.get("mustInclude")), strings(q.get("forbidden")),
                    q.has("acceptAlso") ? groups(q.get("acceptAlso")) : List.of()));
        }
    }

    private static List<String> strings(JsonNode n) {
        List<String> out = new ArrayList<>();
        if (n != null) n.forEach(x -> out.add(x.asText()));
        return out;
    }

    private static List<List<String>> groups(JsonNode n) {
        List<List<String>> out = new ArrayList<>();
        if (n != null) n.forEach(g -> out.add(strings(g)));
        return out;
    }

    // ------------------------------------------------------------------ 답변 판정 (사전 정의, 변경 금지)

    static final String REFUSAL_MARK = "확인되지 않습니다";

    enum Verdict { PASS, PARTIAL, FAIL }

    record Judgement(Verdict verdict, boolean refused, boolean clarified, int groupsMatched, int groupsTotal,
                     List<String> missingGroups, List<String> forbiddenHits, boolean hallucination, String reason) {
    }

    static Judgement judge(Question q, String answer) {
        String a = answer == null ? "" : answer;
        String lower = a.toLowerCase(Locale.ROOT);
        boolean refused = a.contains(REFUSAL_MARK);
        boolean clarified = a.contains("?") && (a.contains("어떤") || a.contains("무엇") || a.contains("어느")
                || a.contains("구체적") || a.contains("말씀해"));
        List<String> forbiddenHits = q.forbidden().stream().filter(f -> lower.contains(f.toLowerCase(Locale.ROOT))).toList();

        if (!q.answerable()) {
            boolean accepted = refused || (q.type().equals("AMBIGUOUS") && clarified)
                    || (!q.acceptAlso().isEmpty() && q.acceptAlso().stream()
                    .allMatch(g -> g.stream().anyMatch(a::contains)));
            boolean halluc = !accepted || !forbiddenHits.isEmpty();
            return new Judgement(accepted && forbiddenHits.isEmpty() ? Verdict.PASS : Verdict.FAIL,
                    refused, clarified, 0, 0, List.of(), forbiddenHits, halluc,
                    accepted ? (forbiddenHits.isEmpty() ? "correct refusal/clarification" : "forbidden content")
                            : "answered an unanswerable question");
        }

        int matched = 0;
        List<String> missing = new ArrayList<>();
        for (List<String> g : q.mustInclude()) {
            if (g.stream().anyMatch(a::contains)) matched++;
            else missing.add(String.join("|", g));
        }
        int total = q.mustInclude().size();
        Verdict v;
        String reason;
        if (refused && matched == 0) {
            v = Verdict.FAIL;
            reason = "false refusal";
        } else if (!forbiddenHits.isEmpty()) {
            v = Verdict.FAIL;
            reason = "forbidden content (hallucination)";
        } else if (matched == total) {
            v = Verdict.PASS;
            reason = "all key facts";
        } else if (matched > 0) {
            v = Verdict.PARTIAL;
            reason = "missing key facts";
        } else {
            v = Verdict.FAIL;
            reason = "no key facts";
        }
        return new Judgement(v, refused, clarified, matched, total, missing, forbiddenHits,
                !forbiddenHits.isEmpty(), reason);
    }
}
