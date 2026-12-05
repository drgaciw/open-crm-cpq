package com.opencrm.document.render;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamWriter;
import org.springframework.stereotype.Component;

/**
 * A minimal WordprocessingML package (ECMA-376) written with the JDK: three parts, no external relationships, no
 * fields and no macros. The XML writer escapes all user text; nothing is parsed.
 */
@Component
public class DocxDocumentRenderer {

    private static final String W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";

    private static final String CONTENT_TYPES = """
            <?xml version="1.0" encoding="UTF-8"?>
            <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
            <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
            <Default Extension="xml" ContentType="application/xml"/>
            <Override PartName="/word/document.xml"
             ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
            </Types>
            """;

    private static final String RELATIONSHIPS = """
            <?xml version="1.0" encoding="UTF-8"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
            <Relationship Id="rId1" Target="word/document.xml"
             Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument"/>
            </Relationships>
            """;

    public byte[] render(QuoteDocumentModel model) {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            try (ZipOutputStream zip = new ZipOutputStream(out)) {
                part(zip, "[Content_Types].xml", CONTENT_TYPES.getBytes(StandardCharsets.UTF_8));
                part(zip, "_rels/.rels", RELATIONSHIPS.getBytes(StandardCharsets.UTF_8));
                part(zip, "word/document.xml", body(model));
            }
            return out.toByteArray();
        } catch (IOException | XMLStreamException e) {
            throw new IllegalStateException("DOCX rendering failed", e);
        }
    }

    private static void part(ZipOutputStream zip, String name, byte[] bytes) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(bytes);
        zip.closeEntry();
    }

    private static byte[] body(QuoteDocumentModel model) throws XMLStreamException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        XMLStreamWriter xml = XMLOutputFactory.newInstance().createXMLStreamWriter(out, "UTF-8");
        xml.writeStartDocument("UTF-8", "1.0");
        xml.writeStartElement("w", "document", W);
        xml.writeNamespace("w", W);
        xml.writeStartElement("w", "body", W);
        paragraph(xml, model.title(), 32);
        for (QuoteDocumentModel.Field field : model.header()) {
            paragraph(xml, field.label() + ": " + field.value(), 0);
        }
        table(xml, model);
        paragraph(xml, model.total().label() + ": " + model.total().value(), 0);
        for (QuoteDocumentModel.Section section : model.clauses()) {
            paragraph(xml, section.title(), 26);
            paragraph(xml, section.body(), 0);
        }
        xml.writeEndElement();
        xml.writeEndElement();
        xml.writeEndDocument();
        xml.close();
        return out.toByteArray();
    }

    private static void table(XMLStreamWriter xml, QuoteDocumentModel model) throws XMLStreamException {
        xml.writeStartElement("w", "tbl", W);
        xml.writeStartElement("w", "tblPr", W);
        xml.writeEmptyElement("w", "tblW", W);
        xml.writeAttribute("w", W, "w", "5000");
        xml.writeAttribute("w", W, "type", "pct");
        xml.writeEndElement();
        xml.writeStartElement("w", "tblGrid", W);
        for (int i = 0; i < model.columns().size(); i++) {
            xml.writeEmptyElement("w", "gridCol", W);
        }
        xml.writeEndElement();
        row(xml, model.columns());
        for (List<String> row : model.rows()) {
            row(xml, row);
        }
        xml.writeEndElement();
    }

    private static void row(XMLStreamWriter xml, List<String> cells) throws XMLStreamException {
        xml.writeStartElement("w", "tr", W);
        for (String cell : cells) {
            xml.writeStartElement("w", "tc", W);
            paragraph(xml, cell, 0);
            xml.writeEndElement();
        }
        xml.writeEndElement();
    }

    /** One paragraph; embedded newlines become line breaks. {@code halfPoints} 0 keeps the default size. */
    private static void paragraph(XMLStreamWriter xml, String text, int halfPoints) throws XMLStreamException {
        xml.writeStartElement("w", "p", W);
        xml.writeStartElement("w", "r", W);
        if (halfPoints > 0) {
            xml.writeStartElement("w", "rPr", W);
            xml.writeEmptyElement("w", "sz", W);
            xml.writeAttribute("w", W, "val", Integer.toString(halfPoints));
            xml.writeEndElement();
        }
        String[] lines = text.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            if (i > 0) {
                xml.writeEmptyElement("w", "br", W);
            }
            xml.writeStartElement("w", "t", W);
            xml.writeAttribute("xml", "http://www.w3.org/XML/1998/namespace", "space", "preserve");
            xml.writeCharacters(lines[i]);
            xml.writeEndElement();
        }
        xml.writeEndElement();
        xml.writeEndElement();
    }
}
