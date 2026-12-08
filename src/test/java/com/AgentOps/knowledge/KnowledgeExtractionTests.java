package com.AgentOps.knowledge;

import com.AgentOps.exceptions.BadRequestException;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

class KnowledgeExtractionTests {
    @Test
    void extractsPdfPagesIndependently() throws Exception {
        try (var pdf = new PDDocument(); var bytes = new ByteArrayOutputStream()) {
            for (String text : new String[]{"Returns policy", "Delivery FAQ"}) {
                var page = new PDPage();
                pdf.addPage(page);
                try (var stream = new PDPageContentStream(pdf, page)) {
                    stream.beginText();
                    stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                    stream.newLineAtOffset(50, 700);
                    stream.showText(text);
                    stream.endText();
                }
            }
            pdf.save(bytes);
            var chunks = KnowledgeExtraction.extract("handbook.pdf", bytes.toByteArray());
            assertEquals(2, chunks.size());
            assertEquals(new KnowledgeExtraction.Chunk("Returns policy", 1, 1), chunks.getFirst());
            assertEquals(new KnowledgeExtraction.Chunk("Delivery FAQ", 2, 2), chunks.getLast());
        }
    }

    @Test
    void chunksMarkdownAndRejectsEmptyOrInvalidInput() {
        var chunks = KnowledgeExtraction.extract("faq.md", "Returns and delivery FAQ. ".repeat(120).getBytes(StandardCharsets.UTF_8));
        assertTrue(chunks.size() > 1);
        assertTrue(chunks.stream().allMatch(chunk -> chunk.page() == null && chunk.content().length() <= 900));
        assertThrows(BadRequestException.class, () -> KnowledgeExtraction.extract("empty.md", new byte[]{' '}));
        assertThrows(BadRequestException.class, () -> KnowledgeExtraction.extract("invalid.md", new byte[]{(byte) 0xff}));
        assertThrows(BadRequestException.class, () -> KnowledgeExtraction.extract("invalid.pdf", new byte[]{'x'}));
    }
}
