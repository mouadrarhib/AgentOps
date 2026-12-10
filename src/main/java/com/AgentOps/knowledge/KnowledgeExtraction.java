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
import java.util.regex.Pattern;

final class KnowledgeExtraction {
    private static final int MAX_PAGES = 120;
    private static final int MAX_CHUNKS = 120;
    private static final int CHUNK_LENGTH = 900;
    private static final int OVERLAP = 120;
    private static final Pattern HEADING = Pattern.compile("^ {0,3}#{1,6}(?:[ \\t]+\\S.*)?[ \\t]*$");
    private static final Pattern FENCE = Pattern.compile("^ {0,3}(`{3,}|~{3,})(.*)$");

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
                splitMarkdown(StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString(), chunks);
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

    private static void splitMarkdown(String text, List<Chunk> chunks) {
        var section = new StringBuilder();
        boolean hasBody = false;
        boolean titlePreamble = false;
        String openFence = null;
        for (String line : text.split("\\R")) {
            var fence = FENCE.matcher(line);
            if (openFence != null) {
                if (fence.matches() && fence.group(1).startsWith(openFence) && fence.group(2).isBlank()) {
                    openFence = null;
                }
            } else if (fence.matches()) {
                openFence = fence.group(1);
                hasBody = true;
            } else if (HEADING.matcher(line).matches()) {
                // Keep the title, introduction and heading-only ancestors with the first section.
                String heading = line.stripLeading();
                boolean firstSubheading = titlePreamble && heading.startsWith("##");
                if (hasBody && !firstSubheading) {
                    split(section.toString(), null, chunks);
                    section.setLength(0);
                    hasBody = false;
                }
                titlePreamble = section.toString().isBlank() && chunks.isEmpty() && !heading.startsWith("##");
            } else if (!line.isBlank()) {
                hasBody = true;
            }
            section.append(line).append('\n');
        }
        split(section.toString(), null, chunks);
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
