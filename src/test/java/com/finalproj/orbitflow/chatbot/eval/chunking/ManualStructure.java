package com.finalproj.orbitflow.chatbot.eval.chunking;

import java.util.ArrayList;
import java.util.List;

/**
 * 매뉴얼 Markdown 원본의 줄 단위 구조(제목/표/목록/문단)와 각 줄의 정규화 좌표.
 * 청크 품질 지표(제목 고립, 표 분할, 조건·예외 분리, 문장 중간 분할)를 계산하는 데 쓴다.
 */
public final class ManualStructure {

    public enum Kind { HEADING, TABLE, LIST, TEXT, RULE }

    public record Line(int no, Kind kind, String text, SourceText.Span span) {
    }

    /** 연속된 표 줄 묶음 */
    public record Table(int firstLine, int lastLine, SourceText.Span span, SourceText.Span headerSpan) {
    }

    /** 목록·표 바로 앞의 안내 문장(예: "예외 사항", "처리 조건 및 정책")과 그 다음 블록의 첫 줄 */
    public record LeadIn(Line lead, Line firstItem) {
    }

    private final List<Line> lines = new ArrayList<>();
    private final List<Table> tables = new ArrayList<>();
    private final List<LeadIn> leadIns = new ArrayList<>();
    private final boolean[] lineEndAt; // 정규화 좌표 i 다음에 원문 줄바꿈이 있었는지

    public ManualStructure(String raw, SourceText source) {
        String[] rawLines = raw.split("\n", -1);
        List<String> bodies = new ArrayList<>();
        List<Integer> numbers = new ArrayList<>();
        for (int i = 0; i < rawLines.length; i++) {
            if (!rawLines[i].isBlank()) {
                bodies.add(rawLines[i]);
                numbers.add(i);
            }
        }
        List<SourceText.Span> spans = source.locate(bodies);
        lineEndAt = new boolean[source.length() + 1];
        for (int k = 0; k < bodies.size(); k++) {
            String t = bodies.get(k).trim();
            Kind kind = t.startsWith("#") ? Kind.HEADING
                    : t.startsWith("|") ? Kind.TABLE
                    : t.equals("---") ? Kind.RULE
                    : t.matches("^(-|\\d+\\.)\\s+.*") ? Kind.LIST
                    : Kind.TEXT;
            SourceText.Span sp = spans.get(k);
            lines.add(new Line(numbers.get(k), kind, t, sp));
            if (sp.located()) lineEndAt[sp.end()] = true;
        }
        // 표
        for (int k = 0; k < lines.size(); k++) {
            if (lines.get(k).kind() != Kind.TABLE) continue;
            int j = k;
            while (j + 1 < lines.size() && lines.get(j + 1).kind() == Kind.TABLE
                    && lines.get(j + 1).no() == lines.get(j).no() + 1) j++;
            SourceText.Span span = new SourceText.Span(lines.get(k).span().start(), lines.get(j).span().end());
            SourceText.Span header = new SourceText.Span(lines.get(k).span().start(),
                    lines.get(Math.min(k + 1, j)).span().end());
            tables.add(new Table(k, j, span, header));
            k = j;
        }
        // 안내 문장 → 목록/표
        for (int k = 0; k + 1 < lines.size(); k++) {
            Line cur = lines.get(k);
            Line next = lines.get(k + 1);
            if (cur.kind() == Kind.TEXT && (next.kind() == Kind.LIST || next.kind() == Kind.TABLE)
                    && cur.text().length() <= 60) {
                leadIns.add(new LeadIn(cur, next));
            }
        }
    }

    public List<Line> lines() {
        return lines;
    }

    public List<Table> tables() {
        return tables;
    }

    public List<LeadIn> leadIns() {
        return leadIns;
    }

    /** 정규화 좌표 end 직전이 원문 줄 끝인지 */
    public boolean isLineEnd(int end) {
        return end >= 0 && end < lineEndAt.length && lineEndAt[end];
    }
}
