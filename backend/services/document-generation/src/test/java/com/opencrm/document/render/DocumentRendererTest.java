package com.opencrm.document.render;

import static com.opencrm.document.render.RenderFixtures.clauses;
import static com.opencrm.document.render.RenderFixtures.snapshot;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.document.dto.QuoteVersionSnapshot;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.NodeList;

class DocumentRendererTest {
    private final QuoteDocumentComposer composer = new QuoteDocumentComposer();
    private final PdfDocumentRenderer pdf = new PdfDocumentRenderer();
    private final DocxDocumentRenderer docx = new DocxDocumentRenderer();

    private static final String HOSTILE = "<img src=\"URL\"/> ${7*7} #{T(java.lang.Runtime)} &xxe; <!DOCTYPE x>";

    private static String pdfText(byte[] bytes) throws IOException {
        try (PDDocument document = PDDocument.load(bytes)) {
            return new PDFTextStripper().getText(document).replace((char) 0xA0, ' ').replace((char) 0x202F, ' ');
        }
    }

    private static Map<String, byte[]> unzip(byte[] bytes) throws IOException {
        Map<String, byte[]> parts = new HashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                parts.put(entry.getName(), zip.readAllBytes());
            }
        }
        return parts;
    }

    private static String docxText(byte[] bytes) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        Document xml = factory.newDocumentBuilder()
                .parse(new ByteArrayInputStream(unzip(bytes).get("word/document.xml")));
        NodeList paragraphs = xml.getElementsByTagNameNS(
                "http://schemas.openxmlformats.org/wordprocessingml/2006/main", "p");
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < paragraphs.getLength(); i++) {
            NodeList parts = ((org.w3c.dom.Element) paragraphs.item(i)).getElementsByTagNameNS("*", "*");
            for (int j = 0; j < parts.getLength(); j++) {
                switch (parts.item(j).getLocalName()) {
                    case "t" -> text.append(parts.item(j).getTextContent());
                    case "br" -> text.append('\n');
                    default -> { }
                }
            }
            text.append('\n');
        }
        return text.toString().replace((char) 0xA0, ' ').replace((char) 0x202F, ' ');
    }

    @Test
    void pdfCarriesLocalisedAmountsDatesAndClauses() throws Exception {
        byte[] bytes = pdf.render(composer.compose(3, "fr-FR", snapshot("EUR", "Licence éàç"), clauses("Conditions")));

        assertThat(new String(bytes, 0, 5, StandardCharsets.US_ASCII)).isEqualTo("%PDF-");
        assertThat(pdfText(bytes)).contains("Devis", "1 234,50 €", "5 mars 2026", "Licence éàç", "Conditions")
                .doesNotContain("#");
    }

    /** Every supported locale's separators, signs and labels must exist in the embedded font. */
    @ParameterizedTest
    @ValueSource(strings = {"en-US", "en-GB", "de-DE", "de-AT", "de-CH", "fr-FR", "fr-CH", "es-ES"})
    void everySupportedLocaleRendersToPdfIncludingNegativeLargeAmounts(String locale) throws Exception {
        QuoteVersionSnapshot credit = new QuoteVersionSnapshot("Q", "C", "CHF", LocalDate.of(2026, 12, 31), null,
                List.of(new QuoteVersionSnapshot.Line("Credit", new BigDecimal("1000000"),
                        new BigDecimal("-1.5"), new BigDecimal("-1500000"))), new BigDecimal("-1500000"));

        assertThat(pdf.render(composer.compose(1, locale, credit, List.of()))).isNotEmpty();
    }

    @Test
    void pdfRefusesTextTheEmbeddedFontCannotDraw() {
        QuoteDocumentModel model = composer.compose(1, "en-US", snapshot("EUR", "漢字"), clauses("Body"));

        assertThatThrownBy(() -> pdf.render(model)).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo("UNRENDERABLE_TEXT"));
    }

    @Test
    void userTextIsDrawnLiterallyAndNothingIsFetched() throws Exception {
        AtomicInteger hits = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            hits.incrementAndGet();
            exchange.sendResponseHeaders(404, -1);
            exchange.close();
        });
        server.start();
        try {
            String hostile = HOSTILE.replace("URL", "http://127.0.0.1:" + server.getAddress().getPort() + "/p");
            QuoteDocumentModel model = composer.compose(1, "en-US", snapshot("EUR", "Seat"), clauses(hostile));

            String fromPdf = pdfText(pdf.render(model)).replaceAll("\\s+", "");
            String fromDocx = docxText(docx.render(model)).replaceAll("\\s+", "");

            assertThat(fromPdf).contains("${7*7}", "&xxe;", "<!DOCTYPEx>", "<imgsrc=");
            assertThat(fromDocx).contains(hostile.replaceAll("\\s+", ""));
            assertThat(hits).hasValue(0);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void docxIsAWordPackageWithLocalisedContent() throws Exception {
        byte[] bytes = docx.render(composer.compose(3, "de-DE", snapshot("EUR", "Lizenz"), clauses("Zeile 1\nZeile 2")));

        assertThat(unzip(bytes)).containsOnlyKeys("[Content_Types].xml", "_rels/.rels", "word/document.xml");
        assertThat(docxText(bytes)).contains("Angebot", "1.234,50 €", "5. März 2026", "Lizenz", "Zeile 1\nZeile 2");
    }
}
