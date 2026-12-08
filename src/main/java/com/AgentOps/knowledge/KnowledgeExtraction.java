package com.AgentOps.knowledge;

import com.AgentOps.exceptions.BadRequestException;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class KnowledgeExtraction {
    private static final int MAX_PAGES = 120;
    private static final int MAX_CHUNKS = 120;
    private static final int CHUNK_LENGTH = 900;
    private static final int OVERLAP = 120;

    private KnowledgeExtraction() {}

    static List<Chunk> extract(String name, byte[] bytes) {
        List<Chunk> chunks = new ArrayList<>();
        String extension = name.toLowerCase(Locale.ROOT);
        try {
            if (extension.endsWith(".pdf")) {
                try (var pdf = Loader.loadPDF(bytes)) {
                    if (pdf.isEncrypted() || pdf.getNumberOfPages() > MAX_PAGES) {
                        throw new BadRequestException("Upload an unencrypted PDF with at most 120 pages.");
                    }
                    var stripper = new PDFTextStripper();
                    for (int page = 1; page <= pdf.getNumberOfPages(); page++) {
                        stripper.setStartPage(page);
                        stripper.setEndPage(page);
                        split(stripper.getText(pdf), page, chunks);
                    }
                }
            } else if (extension.endsWith(".md") || extension.endsWith(".markdown")) {
                split(StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString(), null, chunks);
            } else {
                throw new BadRequestException("Upload a PDF or a UTF-8 Markdown file.");
            }
        } catch (IOException exception) {
            throw new BadRequestException("The document could not be read as PDF or UTF-8 Markdown.");
        }
        if (chunks.isEmpty()) {
            throw new BadRequestException("No extractable text was found. Scanned PDFs require OCR before uploading.");
        }
        return List.copyOf(chunks);
    }

    private static void split(String text, Integer page, List<Chunk> chunks) {
        text = text.replaceAll("[\\p{Cc}\\p{Cf}\\s\\p{Zs}]+", " ").strip();
        int start = 0;
        while (start < text.length()) {
            if (chunks.size() == MAX_CHUNKS) {
                throw new BadRequestException("The extracted text exceeds the 120-chunk limit. Split the document into smaller files.");
            }
            int end = Math.min(start + CHUNK_LENGTH, text.length());
            if (end < text.length()) {
                int boundary = text.lastIndexOf(' ', end);
                if (boundary > start + CHUNK_LENGTH / 2) {
                    end = boundary;
                } else if (Character.isLowSurrogate(text.charAt(end))) {
                    end--;
                }
            }
            chunks.add(new Chunk(text.substring(start, end).strip(), page, chunks.size() + 1));
            if (end == text.length()) {
                break;
            }
            start = end - OVERLAP;
            if (Character.isLowSurrogate(text.charAt(start))) {
                start++;
            }
        }
    }

    record Chunk(String content, Integer page, int number) {}
}
