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
    void keepsMarkdownPolicySectionsWholeAndIgnoresHeadingsInsideCodeFences() {
        var chunks = KnowledgeExtraction.extract("policy.md", """
                # Northstar policies
                Fictional customer policy.

                ## Returns
                Return unused items within 21 days.

                ## Exchanges
                Exchanges depend on stock.
                ~~~markdown
                ## Example, not a new section
                ~~~

                ## Refunds
                Banks post refunds after issuance.
                """.getBytes(StandardCharsets.UTF_8));
        assertEquals(3, chunks.size());
        assertEquals(new KnowledgeExtraction.Chunk(
                "# Northstar policies Fictional customer policy. ## Returns Return unused items within 21 days.", null, 1),
                chunks.get(0));
        assertTrue(chunks.get(1).content().contains("Example, not a new section"));
        assertEquals(new KnowledgeExtraction.Chunk("## Refunds Banks post refunds after issuance.", null, 3), chunks.get(2));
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
