package com.finalproj.orbitflow.chatbot.manual.service;

import com.finalproj.orbitflow.global.exception.InvalidRequestException;
import dev.langchain4j.data.document.BlankDocumentException;
import dev.langchain4j.data.document.Document;
import dev.langchain4j.data.document.DocumentParser;
import dev.langchain4j.data.document.DocumentSplitter;
import dev.langchain4j.data.document.parser.TextDocumentParser;
import dev.langchain4j.data.document.parser.apache.pdfbox.ApachePdfBoxDocumentParser;
import dev.langchain4j.data.document.splitter.DocumentSplitters;
import dev.langchain4j.data.segment.TextSegment;
import org.apache.poi.hwpf.HWPFDocument;
import org.apache.poi.hwpf.extractor.WordExtractor;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;

/**
 * 매뉴얼 파일 파싱과 청크 분할. 업로드와 기존 매뉴얼 백필이 같은 코드를 써야
 * Chroma 벡터와 manual_chunk 의 (file_id, index) 가 정확히 대응한다.
 *
 * @author : rlagkdus
 * @filename : ManualDocumentProcessor
 * @since : 2026. 11. 29.
 */
public final class ManualDocumentProcessor {

    public static final List<String> ALLOWED_EXTENSIONS = List.of(".txt", ".pdf", ".doc");
    public static final int CHUNK_SIZE = 500;
    public static final int CHUNK_OVERLAP = 100;

    private ManualDocumentProcessor() {
    }

    public static String extractExtension(String originalFileName) {
        int dot = originalFileName.lastIndexOf('.');
        if (dot < 0) {
            throw new InvalidRequestException("TXT, PDF, DOC 파일만 업로드 가능합니다.");
        }
        return originalFileName.substring(dot).toLowerCase();
    }

    /** 파싱 후 recursive(500, 100) 로 분할한다. 텍스트가 없는 문서는 InvalidRequestException. */
    public static List<TextSegment> parseAndSplit(InputStream in, String fileExtension) throws IOException {
        Document document;
        try {
            switch (fileExtension) {
                case ".pdf":
                    DocumentParser pdfParser = new ApachePdfBoxDocumentParser();
                    document = pdfParser.parse(in);
                    break;

                case ".txt":
                    DocumentParser txtParser = new TextDocumentParser();
                    document = txtParser.parse(in);
                    break;

                case ".doc":
                    String docText = extractTextFromDoc(in);
                    if (docText == null || docText.isBlank()) {
                        throw new BlankDocumentException();
                    }
                    document = new Document(docText);
                    break;

                default:
                    throw new InvalidRequestException("지원하지 않는 파일 형식입니다.");
            }
        } catch (BlankDocumentException e) {
            // 스캔 이미지 PDF 등 텍스트가 없는 문서: 빈 매뉴얼이 "성공"으로 등록되지 않도록 차단
            throw new InvalidRequestException("문서에서 텍스트를 추출할 수 없습니다. 스캔 이미지가 아닌 텍스트 문서를 업로드해 주세요.");
        }

        DocumentSplitter splitter = DocumentSplitters.recursive(CHUNK_SIZE, CHUNK_OVERLAP);
        return splitter.split(document);
    }

    /** 분할기가 넣은 index 메타데이터(= Chroma 메타데이터 index). */
    public static int chunkIndex(TextSegment segment) {
        Object v = segment.metadata().toMap().get("index");
        if (v == null) {
            throw new IllegalStateException("분할 결과에 index 메타데이터가 없습니다.");
        }
        return Integer.parseInt(v.toString().trim());
    }

    private static String extractTextFromDoc(InputStream inputStream) throws IOException {
        try {
            HWPFDocument document = new HWPFDocument(inputStream);
            WordExtractor extractor = new WordExtractor(document);
            String text = extractor.getText();
            extractor.close();
            document.close();
            return text;
        } catch (Exception e) {
            throw new IOException("DOC 파일 파싱 중 오류가 발생했습니다: " + e.getMessage(), e);
        }
    }
}
