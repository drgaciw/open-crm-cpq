package com.opencrm.document.render;

import com.opencrm.common.exception.BusinessException;
import com.openhtmltopdf.pdfboxout.PdfRendererBuilder;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.stream.Stream;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.apache.fontbox.ttf.CmapLookup;
import org.apache.fontbox.ttf.TTFParser;
import org.apache.fontbox.ttf.TrueTypeFont;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

/**
 * PDF through openhtmltopdf. The XHTML tree is built node by node, so user text is only ever a text node: no markup is
 * parsed, no expression is evaluated, and every resource URI resolves to nothing.
 */
@Component
public class PdfDocumentRenderer {

    /** Liberation Sans (SIL OFL), shipped inside the PDFBox jar already on the classpath. */
    private static final String FONT = "/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf";
    private static final String FAMILY = "Liberation Sans";
    private static final String CSS = "@page { size: A4; margin: 18mm; }"
            + " body { font-family: 'Liberation Sans'; font-size: 10pt; }"
            + " h1, h2, th { font-weight: normal; }"
            + " table { width: 100%; border-collapse: collapse; table-layout: fixed; }"
            + " th, td { border-bottom: 0.5pt solid #888; padding: 3pt; text-align: left; vertical-align: top;"
            + " word-wrap: break-word; }"
            + " p { white-space: pre-wrap; word-wrap: break-word; margin: 0 0 4pt 0; }";

    public byte[] render(QuoteDocumentModel model) {
        requireGlyphs(model);
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PdfRendererBuilder builder = new PdfRendererBuilder();
            builder.useFont(PdfDocumentRenderer::font, FAMILY);
            builder.useUriResolver((_, _) -> null);
            builder.withW3cDocument(xhtml(model), null);
            builder.toStream(out);
            builder.run();
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException("PDF rendering failed", e);
        }
    }

    private static InputStream font() {
        InputStream stream = PdfDocumentRenderer.class.getResourceAsStream(FONT);
        if (stream == null) {
            throw new IllegalStateException("PDF font missing from the classpath: " + FONT);
        }
        return stream;
    }

    /** A character without a glyph would be printed as a placeholder; refuse instead of sending a damaged proposal. */
    private static void requireGlyphs(QuoteDocumentModel model) {
        try (InputStream stream = font(); TrueTypeFont font = new TTFParser().parse(stream)) {
            CmapLookup cmap = font.getUnicodeCmapLookup();
            boolean missing = strings(model).flatMapToInt(string -> string.codePoints())
                    .anyMatch(c -> c != '\n' && cmap.getGlyphId(c) == 0);
            if (missing) {
                throw new BusinessException("Text contains characters the PDF font cannot draw",
                        HttpStatus.UNPROCESSABLE_CONTENT, "UNRENDERABLE_TEXT");
            }
        } catch (IOException e) {
            throw new UncheckedIOException("PDF font could not be read", e);
        }
    }

    private static Stream<String> strings(QuoteDocumentModel model) {
        return Stream.of(
                        Stream.of(model.title(), model.total().label(), model.total().value()),
                        model.header().stream().flatMap(f -> Stream.of(f.label(), f.value())),
                        model.columns().stream(),
                        model.rows().stream().flatMap(list -> list.stream()),
                        model.clauses().stream().flatMap(s -> Stream.of(s.title(), s.body())))
                .flatMap(s -> s);
    }

    private static Document xhtml(QuoteDocumentModel model) {
        Document document;
        try {
            document = DocumentBuilderFactory.newInstance().newDocumentBuilder().newDocument();
        } catch (ParserConfigurationException e) {
            throw new IllegalStateException(e);
        }
        Element html = document.createElement("html");
        html.setAttribute("lang", model.languageTag());
        document.appendChild(html);
        element(element(html, "head", null), "style", CSS);
        Element body = element(html, "body", null);
        element(body, "h1", model.title());
        model.header().forEach(f -> element(body, "p", f.label() + ": " + f.value()));
        Element table = element(body, "table", null);
        row(table, "th", model.columns());
        model.rows().forEach(r -> row(table, "td", r));
        element(body, "p", model.total().label() + ": " + model.total().value());
        model.clauses().forEach(section -> {
            element(body, "h2", section.title());
            element(body, "p", section.body());
        });
        return document;
    }

    private static void row(Element table, String cell, List<String> values) {
        Element row = element(table, "tr", null);
        values.forEach(value -> element(row, cell, value));
    }

    private static Element element(Element parent, String name, String text) {
        Element child = parent.getOwnerDocument().createElement(name);
        if (text != null) {
            child.appendChild(parent.getOwnerDocument().createTextNode(text));
        }
        parent.appendChild(child);
        return child;
    }
}
