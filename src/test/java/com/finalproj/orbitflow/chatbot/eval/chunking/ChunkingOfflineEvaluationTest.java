package com.finalproj.orbitflow.chatbot.eval.chunking;

import com.finalproj.orbitflow.chatbot.eval.chunking.ChunkingStrategies.Chunk;
import com.finalproj.orbitflow.chatbot.eval.chunking.ChunkingStrategies.Strategy;
import com.finalproj.orbitflow.chatbot.eval.chunking.SourceText.Span;
import dev.langchain4j.data.segment.TextSegment;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 외부 API 를 쓰지 않는 청킹 평가 (비용 0원).
 *
 * <ol>
 *   <li>매뉴얼 파싱 검증: TXT / PDF / DOC 를 운영과 같은 파서로 읽어 제목·표·목록 손실을 측정</li>
 *   <li>운영 업로드 경로(ManualUploadService)로 Baseline 청크 생성 → 직접 호출한 recursive(500,100) 과 동일한지 확인</li>
 *   <li>청킹 설정별 청크 품질 지표와 청크 원문 저장</li>
 * </ol>
 *
 * 실행: {@code RAG_CHUNK_EVAL=offline ./gradlew test --tests '*ChunkingOfflineEvaluationTest*'}
 * 결과: docs/rag-chunking-eval/results/offline/
 */
@EnabledIfEnvironmentVariable(named = "RAG_CHUNK_EVAL", matches = "offline|all")
class ChunkingOfflineEvaluationTest {

    private static final Path OUT = EvalSupport.RESULTS.resolve("offline");

    /** 비교 대상 설정. 크기 단위는 문자. overlap 은 크기의 0/10/20% */
    static List<Strategy> experimentStrategies() {
        List<Strategy> list = new ArrayList<>();
        for (int size : new int[]{200, 300, 500, 800, 1000}) {
            for (int pct : new int[]{0, 10, 20}) {
                list.add(ChunkingStrategies.recursive(size, size * pct / 100));
            }
        }
        list.add(ChunkingStrategies.fixed(500, 100));
        list.add(ChunkingStrategies.structure(500, 100));
        list.add(ChunkingStrategies.structure(800, 100));
        return list;
    }

    @Test
    void evaluate() throws Exception {
        Files.createDirectories(OUT);
        String raw = Files.readString(EvalSupport.MANUAL_MD);

        Map<String, Object> manualInfo = new LinkedHashMap<>();
        manualInfo.put("file", EvalSupport.MANUAL_MD.toString());
        manualInfo.put("sha256", EvalSupport.sha256(EvalSupport.MANUAL_MD));
        manualInfo.put("uploadFile", EvalSupport.UPLOAD_FILE.toString());
        manualInfo.put("uploadFileSha256", EvalSupport.sha256(EvalSupport.UPLOAD_FILE));
        manualInfo.put("chars", raw.length());
        manualInfo.put("lines", raw.split("\n", -1).length);

        // ---------------- 1. 파싱 검증
        Map<String, Object> parsing = parsingCheck(raw);
        EvalSupport.write(OUT.resolve("parsing-verification.json"), Map.of("manual", manualInfo, "formats", parsing));

        // ---------------- 2. 운영 업로드 경로 Baseline
        String parsedTxt = EvalSupport.parseTxt(EvalSupport.UPLOAD_FILE);
        List<TextSegment> prod = EvalSupport.productionChunks(EvalSupport.UPLOAD_FILE);
        List<Chunk> direct = ChunkingStrategies.recursive(500, 100).split(parsedTxt);
        assertThat(prod).hasSameSizeAs(direct);
        for (int i = 0; i < prod.size(); i++) {
            assertThat(prod.get(i).text()).isEqualTo(direct.get(i).text());
            assertThat(prod.get(i).metadata().getString("index")).isEqualTo(String.valueOf(i));
        }
        Map<String, Object> prodMeta = new LinkedHashMap<>(prod.get(0).metadata().toMap());
        Map<String, Object> baselineCheck = new LinkedHashMap<>();
        baselineCheck.put("productionChunkCount", prod.size());
        baselineCheck.put("identicalToDirectRecursive500_100", true);
        baselineCheck.put("sampleMetadata", prodMeta);
        EvalSupport.write(OUT.resolve("baseline-production-path-check.json"), baselineCheck);

        // ---------------- 3. 설정별 청크 품질
        SourceText source = new SourceText(parsedTxt);
        ManualStructure structure = new ManualStructure(parsedTxt, source);
        List<Map<String, Object>> summary = new ArrayList<>();
        for (Strategy s : experimentStrategies()) {
            List<Chunk> chunks = s.split(parsedTxt);
            List<Span> spans = source.locate(chunks.stream().map(Chunk::body).toList());
            Map<String, Object> q = quality(s.id(), chunks, spans, source, structure);
            summary.add(q);
            EvalSupport.write(OUT.resolve("chunks/" + s.id() + ".json"), chunkDump(s.id(), chunks, spans));
        }
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("runAt", Instant.now().toString());
        report.put("manual", manualInfo);
        report.put("structure", Map.of(
                "lines", structure.lines().size(),
                "headings", structure.lines().stream().filter(l -> l.kind() == ManualStructure.Kind.HEADING).count(),
                "tables", structure.tables().size(),
                "tableRows", structure.lines().stream().filter(l -> l.kind() == ManualStructure.Kind.TABLE).count(),
                "listItems", structure.lines().stream().filter(l -> l.kind() == ManualStructure.Kind.LIST).count(),
                "leadIns", structure.leadIns().size()));
        report.put("configs", summary);
        EvalSupport.write(OUT.resolve("chunk-quality.json"), report);
        Files.writeString(OUT.resolve("chunk-quality.md"), markdown(report));
    }

    // ------------------------------------------------------------------ parsing

    private Map<String, Object> parsingCheck(String md) throws Exception {
        List<String> headings = new ArrayList<>();
        List<List<String>> tableRows = new ArrayList<>();
        List<String> listItems = new ArrayList<>();
        List<String> textLines = new ArrayList<>();
        for (String line : md.split("\n")) {
            String t = line.trim();
            if (t.isEmpty() || t.equals("---")) continue;
            if (t.startsWith("#")) headings.add(t.replaceFirst("^#+\\s*", ""));
            else if (t.startsWith("|")) {
                List<String> cells = Arrays.stream(t.replaceAll("^\\||\\|$", "").split("\\|"))
                        .map(String::trim).toList();
                if (!cells.stream().allMatch(c -> c.matches(":?-+:?"))) tableRows.add(cells);
            } else if (t.matches("^(-|\\d+\\.)\\s+.*")) listItems.add(t.replaceFirst("^(-|\\d+\\.)\\s+", ""));
            else textLines.add(t);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        for (String fmt : List.of("txt", "pdf", "doc")) {
            Path p = EvalSupport.FORMATS.resolve("orbitflow-user-manual." + fmt);
            long t0 = System.nanoTime();
            String text = switch (fmt) {
                case "txt" -> EvalSupport.parseTxt(p);
                case "pdf" -> EvalSupport.parsePdf(p);
                default -> EvalSupport.parseDoc(p);
            };
            long ms = (System.nanoTime() - t0) / 1_000_000;
            String compact = stripAll(text);
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("file", p.toString());
            r.put("bytes", Files.size(p));
            r.put("sha256", EvalSupport.sha256(p));
            r.put("parseMs", ms);
            r.put("parsedChars", text.length());
            // 공백 대신 제어 문자(U+0000~U+001F, 줄바꿈·탭 제외)로 추출된 글자 수: 단어 경계 손실 지표
            r.put("controlCharsInsteadOfSpace", text.chars().filter(ch -> ch < 0x20 && ch != '\n' && ch != '\r' && ch != '\t').count());
            r.put("spaceChars", text.chars().filter(ch -> ch == ' ').count());
            // 원문 한 줄이 추출 결과에서 여러 줄로 쪼개진 정도 (PDF 페이지 폭 줄바꿈)
            r.put("lineCount", text.split("\\R").length);
            r.put("headingsFound", ratio(headings.stream().filter(h -> compact.contains(stripAll(h))).count(), headings.size()));
            r.put("listItemsFound", ratio(listItems.stream().filter(h -> compact.contains(stripAll(h))).count(), listItems.size()));
            r.put("textLinesFound", ratio(textLines.stream().filter(h -> compact.contains(stripAll(h))).count(), textLines.size()));
            // 표: 모든 셀이 원문 순서대로 이어져 있으면 행 보존
            long rowsIntact = tableRows.stream().filter(cells -> compact.contains(stripAll(String.join("", cells)))).count();
            long cellsFound = tableRows.stream().flatMap(List::stream).filter(c -> compact.contains(stripAll(c))).count();
            long cellsTotal = tableRows.stream().mapToLong(List::size).sum();
            r.put("tableRowsIntact", ratio(rowsIntact, tableRows.size()));
            r.put("tableCellsFound", ratio(cellsFound, cellsTotal));
            // 줄 구조: 표 행 구분이 줄바꿈으로 남는지 (txt 는 '|' 구분자, 나머지는 셀 사이 구분자 확인)
            r.put("tableRowLineBreaksKept", fmt.equals("txt") ? text.contains("\n|") : rowLineBreakRatio(text, tableRows));
            r.put("sampleHead", text.substring(0, Math.min(400, text.length())));
            out.put(fmt, r);
        }
        return out;
    }

    private static double rowLineBreakRatio(String text, List<List<String>> rows) {
        // 행의 첫 셀이 줄의 시작에 오는 비율
        String[] lines = text.split("\\R");
        Set<String> starts = new HashSet<>();
        for (String l : lines) starts.add(stripAll(l).length() > 0 ? stripAll(l).substring(0, Math.min(8, stripAll(l).length())) : "");
        long ok = rows.stream().filter(c -> {
            String k = stripAll(c.get(0));
            return !k.isEmpty() && starts.contains(k.substring(0, Math.min(8, k.length())));
        }).count();
        return ratio(ok, rows.size());
    }

    private static String stripAll(String s) {
        return s.replaceAll("[\\s\\p{Cntrl}|`#*]", "");
    }

    // ------------------------------------------------------------------ chunk quality

    private Map<String, Object> quality(String id, List<Chunk> chunks, List<Span> spans,
                                        SourceText source, ManualStructure st) {
        int n = chunks.size();
        int[] lens = chunks.stream().mapToInt(c -> c.text().length()).toArray();
        int[] sorted = lens.clone();
        Arrays.sort(sorted);
        double mean = Arrays.stream(lens).average().orElse(0);

        Map<String, Integer> hist = new LinkedHashMap<>();
        int[] edges = {50, 100, 200, 300, 400, 500, 600, 800, 1000, 1200};
        for (int len : lens) {
            String key = null;
            for (int e : edges) {
                if (len <= e) { key = "<=" + e; break; }
            }
            hist.merge(key == null ? ">1200" : key, 1, Integer::sum);
        }

        long unlocated = spans.stream().filter(s -> !s.located()).count();
        int covered = SourceText.coveredChars(new Span(0, source.length()), spans);
        long totalBody = spans.stream().mapToLong(Span::length).sum();

        // 인접 청크 실측 overlap
        List<Integer> overlaps = new ArrayList<>();
        for (int i = 1; i < spans.size(); i++) overlaps.add(spans.get(i - 1).overlap(spans.get(i)));
        long zeroOverlap = overlaps.stream().filter(o -> o == 0).count();

        // 경계 품질: 청크 끝이 원문 줄 끝/문장 끝이 아닌 비율
        int midSentence = 0;
        for (int i = 0; i < spans.size() - 1; i++) {
            Span s = spans.get(i);
            if (!s.located()) continue;
            char last = source.text().charAt(s.end() - 1);
            boolean clean = st.isLineEnd(s.end()) || ".!?。".indexOf(last) >= 0;
            if (!clean) midSentence++;
        }

        // 제목 고립: 제목 줄이 청크의 마지막 줄이거나 청크 전체가 제목뿐
        int headingTotal = 0, headingOrphan = 0;
        List<ManualStructure.Line> lines = st.lines();
        for (int k = 0; k < lines.size() - 1; k++) {
            ManualStructure.Line h = lines.get(k);
            if (h.kind() != ManualStructure.Kind.HEADING) continue;
            ManualStructure.Line next = lines.get(k + 1);
            if (next.kind() == ManualStructure.Kind.HEADING) continue; // 바로 하위 제목이 오는 상위 제목은 제외
            headingTotal++;
            if (!sameChunk(h.span(), next.span(), spans)) headingOrphan++;
        }

        // 표 분할
        int tablesSplit = 0, splitPieces = 0, piecesWithHeader = 0;
        for (ManualStructure.Table t : st.tables()) {
            List<Integer> touching = new ArrayList<>();
            boolean inOne = false;
            for (int i = 0; i < spans.size(); i++) {
                Span s = spans.get(i);
                if (s.overlap(t.span()) > 0) touching.add(i);
                if (s.located() && s.start() <= t.span().start() && s.end() >= t.span().end()) inOne = true;
            }
            if (inOne) continue;
            tablesSplit++;
            for (int i : touching) {
                Span s = spans.get(i);
                if (s.start() <= t.headerSpan().start()) continue; // 머리글이 원래 들어 있는 첫 조각
                splitPieces++;
                String header = t.headerSpan().located()
                        ? source.text().substring(t.headerSpan().start(), Math.min(t.headerSpan().end(), source.length()))
                        : "";
                String firstHeaderLine = header.contains("|---") ? header.substring(0, header.indexOf("|---")).trim() : header;
                if (!firstHeaderLine.isEmpty() && SourceText.normalize(chunks.get(i).text()).contains(firstHeaderLine)) {
                    piecesWithHeader++;
                }
            }
        }

        // 안내 문장과 첫 항목 분리 (조건·예외 분리 사례)
        int leadTotal = 0, leadSplit = 0;
        List<String> leadSplitSamples = new ArrayList<>();
        for (ManualStructure.LeadIn li : st.leadIns()) {
            leadTotal++;
            if (!sameChunk(li.lead().span(), li.firstItem().span(), spans)) {
                leadSplit++;
                if (leadSplitSamples.size() < 8) leadSplitSamples.add(li.lead().text() + " ⟂ " + li.firstItem().text());
            }
        }

        Map<String, Object> q = new LinkedHashMap<>();
        q.put("config", id);
        q.put("chunkCount", n);
        q.put("lenMean", round(mean));
        q.put("lenMin", sorted[0]);
        q.put("lenMedian", sorted[n / 2]);
        q.put("lenMax", sorted[n - 1]);
        q.put("lenHistogram", hist);
        q.put("shortChunkRatio_lt100", ratio(Arrays.stream(lens).filter(l -> l < 100).count(), n));
        q.put("shortChunkRatio_lt50", ratio(Arrays.stream(lens).filter(l -> l < 50).count(), n));
        q.put("midSentenceSplitRatio", ratio(midSentence, Math.max(1, n - 1)));
        q.put("adjacentOverlapMean", round(overlaps.stream().mapToInt(Integer::intValue).average().orElse(0)));
        q.put("adjacentZeroOverlapRatio", ratio(zeroOverlap, Math.max(1, overlaps.size())));
        q.put("duplicationRatio", round((double) totalBody / Math.max(1, covered) - 1.0));
        q.put("sourceCoverage", ratio(covered, source.length()));
        q.put("unlocatedChunks", unlocated);
        q.put("headingSeparatedFromBodyRatio", ratio(headingOrphan, headingTotal));
        q.put("tablesTotal", st.tables().size());
        q.put("tablesSplit", tablesSplit);
        q.put("splitTablePieces", splitPieces);
        q.put("splitTablePiecesWithHeader", piecesWithHeader);
        q.put("leadInTotal", leadTotal);
        q.put("leadInSeparated", leadSplit);
        q.put("leadInSeparatedRatio", ratio(leadSplit, leadTotal));
        q.put("leadInSeparatedSamples", leadSplitSamples);
        return q;
    }

    /** 두 원문 범위가 어떤 한 청크 안에 함께 들어 있는지 */
    private static boolean sameChunk(Span a, Span b, List<Span> spans) {
        if (!a.located() || !b.located()) return false;
        for (Span s : spans) {
            if (s.located() && s.start() <= a.start() && s.end() >= a.end()
                    && s.start() <= b.start() && s.end() >= b.end()) return true;
        }
        return false;
    }

    private Map<String, Object> chunkDump(String id, List<Chunk> chunks, List<Span> spans) {
        List<Map<String, Object>> list = new ArrayList<>();
        for (int i = 0; i < chunks.size(); i++) {
            Chunk c = chunks.get(i);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("index", c.index());
            m.put("start", spans.get(i).start());
            m.put("end", spans.get(i).end());
            m.put("length", c.text().length());
            m.put("section", c.section());
            m.put("text", c.text());
            list.add(m);
        }
        return Map.of("config", id, "coordinate", "whitespace-normalized source offsets", "chunks", list);
    }

    // ------------------------------------------------------------------ report

    @SuppressWarnings("unchecked")
    private String markdown(Map<String, Object> report) {
        StringBuilder sb = new StringBuilder("# 청크 품질 (오프라인, API 미사용)\n\n");
        sb.append("- 실행: ").append(report.get("runAt")).append('\n');
        Map<String, Object> manual = (Map<String, Object>) report.get("manual");
        sb.append("- 매뉴얼 SHA-256: `").append(manual.get("sha256")).append("`\n");
        sb.append("- 문서 구조: ").append(report.get("structure")).append("\n\n");
        sb.append("| 설정 | 청크 수 | 평균 | 최소 | 중앙 | 최대 | <100자 | 문장 중간 분할 | 실측 overlap 평균 | overlap 0 비율 | 중복률 | 제목 분리 | 표 분할(조각/머리글) | 안내문 분리 |\n");
        sb.append("|---|---|---|---|---|---|---|---|---|---|---|---|---|---|\n");
        for (Map<String, Object> q : (List<Map<String, Object>>) report.get("configs")) {
            sb.append("| ").append(q.get("config"))
                    .append(" | ").append(q.get("chunkCount"))
                    .append(" | ").append(q.get("lenMean"))
                    .append(" | ").append(q.get("lenMin"))
                    .append(" | ").append(q.get("lenMedian"))
                    .append(" | ").append(q.get("lenMax"))
                    .append(" | ").append(pct(q.get("shortChunkRatio_lt100")))
                    .append(" | ").append(pct(q.get("midSentenceSplitRatio")))
                    .append(" | ").append(q.get("adjacentOverlapMean"))
                    .append(" | ").append(pct(q.get("adjacentZeroOverlapRatio")))
                    .append(" | ").append(pct(q.get("duplicationRatio")))
                    .append(" | ").append(pct(q.get("headingSeparatedFromBodyRatio")))
                    .append(" | ").append(q.get("tablesSplit")).append("/").append(q.get("tablesTotal"))
                    .append(" (").append(q.get("splitTablePieces")).append("/").append(q.get("splitTablePiecesWithHeader")).append(")")
                    .append(" | ").append(q.get("leadInSeparated")).append("/").append(q.get("leadInTotal"))
                    .append(" |\n");
        }
        return sb.toString();
    }

    private static String pct(Object v) {
        return String.format("%.1f%%", ((Number) v).doubleValue() * 100);
    }

    static double ratio(long a, long b) {
        return b == 0 ? 0.0 : round((double) a / b);
    }

    static double round(double v) {
        return Math.round(v * 10000.0) / 10000.0;
    }
}
