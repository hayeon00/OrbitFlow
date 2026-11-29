package com.finalproj.orbitflow.chatbot.eval.chunking;

import dev.langchain4j.data.document.Document;
import dev.langchain4j.data.document.DocumentSplitter;
import dev.langchain4j.data.document.splitter.DocumentSplitters;
import dev.langchain4j.data.segment.TextSegment;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 비교 실험용 청킹 전략.
 *
 * <ul>
 *   <li>{@code recursive}: 운영 코드와 같은 {@code DocumentSplitters.recursive(size, overlap)} (크기·overlap만 변경)</li>
 *   <li>{@code fixed}: 문자 수 고정 창 + 정확한 문자 overlap (구조 무시 비교군)</li>
 *   <li>{@code structure}: Markdown 제목(#~####)으로 섹션을 먼저 나누고, 섹션이 크면 recursive 로 다시 나눈다.
 *       각 청크 앞에 "[섹션 경로]" 를 붙이고, 표가 잘리면 표 머리글을 반복한다.</li>
 * </ul>
 *
 * 모든 전략의 크기 단위는 운영 코드와 같은 문자 수(String.length)다.
 */
public final class ChunkingStrategies {

    private ChunkingStrategies() {
    }

    /** text: 임베딩·LLM에 들어가는 텍스트, body: 원문에서 온 부분(위치 계산용) */
    public record Chunk(int index, String text, String body, String section) {
    }

    public interface Strategy {
        String id();

        List<Chunk> split(String document);
    }

    // ------------------------------------------------------------------ recursive (운영 방식)

    public static Strategy recursive(int size, int overlap) {
        return new Strategy() {
            public String id() {
                return "recursive_s" + size + "_o" + overlap;
            }

            public List<Chunk> split(String document) {
                DocumentSplitter splitter = DocumentSplitters.recursive(size, overlap);
                List<TextSegment> segs = splitter.split(Document.from(document));
                List<Chunk> out = new ArrayList<>();
                for (int i = 0; i < segs.size(); i++) {
                    String t = segs.get(i).text();
                    out.add(new Chunk(i, t, t, null));
                }
                return out;
            }
        };
    }

    // ------------------------------------------------------------------ fixed window

    public static Strategy fixed(int size, int overlap) {
        if (overlap >= size) throw new IllegalArgumentException("overlap must be < size");
        return new Strategy() {
            public String id() {
                return "fixed_s" + size + "_o" + overlap;
            }

            public List<Chunk> split(String document) {
                String doc = document.trim();
                List<Chunk> out = new ArrayList<>();
                int step = size - overlap;
                int i = 0;
                for (int start = 0; start < doc.length(); start += step) {
                    int end = Math.min(doc.length(), start + size);
                    String t = doc.substring(start, end);
                    out.add(new Chunk(i++, t, t, null));
                    if (end == doc.length()) break;
                }
                return out;
            }
        };
    }

    // ------------------------------------------------------------------ structure-aware

    private static final Pattern HEADING = Pattern.compile("^(#{1,4})\\s+(.+)$");

    public static Strategy structure(int size, int overlap) {
        return new Strategy() {
            public String id() {
                return "structure_s" + size + "_o" + overlap;
            }

            public List<Chunk> split(String document) {
                List<Section> sections = sections(document);
                DocumentSplitter sub = DocumentSplitters.recursive(size, overlap);
                List<Chunk> out = new ArrayList<>();
                int idx = 0;
                for (Section s : sections) {
                    String body = s.body.trim();
                    if (body.isEmpty()) continue;
                    String prefix = s.path.isEmpty() ? "" : "[" + s.path + "]\n";
                    if (body.length() <= size) {
                        out.add(new Chunk(idx++, prefix + body, body, s.path));
                        continue;
                    }
                    String tableHeader = null;
                    for (TextSegment seg : sub.split(Document.from(body))) {
                        String piece = seg.text();
                        String header = tableHeaderFor(body, piece);
                        String text = prefix
                                + (header != null && !piece.startsWith(header) ? header + "\n" : "")
                                + piece;
                        out.add(new Chunk(idx++, text, piece, s.path));
                    }
                }
                return out;
            }
        };
    }

    private record Section(String path, String body) {
    }

    /** 제목 줄을 포함한 섹션 단위 분할. path = 상위 제목들의 경로 */
    static List<Section> sections(String document) {
        List<Section> out = new ArrayList<>();
        String[] titles = new String[5];
        StringBuilder current = new StringBuilder();
        String currentPath = "";
        for (String line : document.split("\n", -1)) {
            Matcher m = HEADING.matcher(line.trim());
            if (m.matches()) {
                if (current.length() > 0) out.add(new Section(currentPath, current.toString()));
                current.setLength(0);
                int level = m.group(1).length();
                titles[level] = m.group(2).trim();
                for (int l = level + 1; l < titles.length; l++) titles[l] = null;
                List<String> parts = new ArrayList<>();
                for (int l = 2; l <= level; l++) if (titles[l] != null) parts.add(titles[l]);
                currentPath = String.join(" > ", parts);
            }
            current.append(line).append('\n');
        }
        if (current.length() > 0) out.add(new Section(currentPath, current.toString()));
        return out;
    }

    /**
     * piece 가 표의 중간 행들만 담고 있으면, 원문 섹션에서 그 표의 머리글 두 줄(열 이름 + 구분선)을 찾아 돌려준다.
     */
    static String tableHeaderFor(String sectionBody, String piece) {
        String first = piece.strip().split("\n", 2)[0].trim();
        if (!first.startsWith("|")) return null;
        String[] lines = sectionBody.split("\n");
        for (int i = 0; i < lines.length; i++) {
            if (!lines[i].trim().equals(first)) continue;
            int j = i;
            while (j > 0 && lines[j - 1].trim().startsWith("|")) j--;
            if (j == i || j + 1 >= lines.length) return null; // 이미 표의 첫 행
            if (j + 1 == i) return null;                       // 구분선 바로 다음 행이 아니라 구분선 자체
            String header = lines[j].trim() + "\n" + lines[j + 1].trim();
            return piece.contains(lines[j].trim()) ? null : header;
        }
        return null;
    }
}
