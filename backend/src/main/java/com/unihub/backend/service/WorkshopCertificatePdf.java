package com.unihub.backend.service;

import com.unihub.backend.service.WorkshopFollowupService.Certificate;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionURI;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.text.Normalizer;
import java.time.format.DateTimeFormatter;

@Component
public class WorkshopCertificatePdf {
    private static final float LEFT = 64;
    private static final float WIDTH = 465;
    private static final DateTimeFormatter ISSUE_DATE = DateTimeFormatter.ofPattern("dd/MM/uuuu");
    private final URI frontend;

    public WorkshopCertificatePdf(@Value("${spring.application.frontend-url}") URI frontend) {
        this.frontend = frontend;
    }

    public byte[] render(Certificate certificate) throws IOException {
        if (certificate.templateVersion() != 1) {
            throw new IllegalArgumentException("Unknown certificate template version");
        }
        String verificationUrl = frontend.resolve("/certificates/verify/" + certificate.verificationCode()).toASCIIString();
        try (var document = new PDDocument(); var bytes = new ByteArrayOutputStream();
             var fontData = new ClassPathResource("fonts/NotoSans-Regular.ttf").getInputStream()) {
            var font = PDType0Font.load(document, fontData);
            var page = new PDPage(PDRectangle.A4);
            document.addPage(page);
            document.getDocumentInformation().setTitle("Chứng nhận tham dự workshop");
            try (var content = new PDPageContentStream(document, page)) {
                content.setStrokingColor(0.34f, 0.21f, 0.81f);
                content.setLineWidth(2);
                content.addRect(36, 36, page.getMediaBox().getWidth() - 72, page.getMediaBox().getHeight() - 72);
                content.stroke();
                content.setNonStrokingColor(0.18f, 0.11f, 0.33f);
                float y = paragraph(content, font, 14, 748, certificate.issuer());
                y = paragraph(content, font, 24, y - 16, "Chứng nhận tham dự workshop");
                y = paragraph(content, font, 13, y - 25, "Đơn vị tổ chức xác nhận");
                y = paragraph(content, font, 21, y - 8, certificate.recipientName());
                y = paragraph(content, font, 13, y - 12, "đã tham dự và check-in tại workshop");
                y = paragraph(content, font, 16, y - 8, certificate.workshopTitle());
                y = paragraph(content, font, 12, y - 25, "Ngày cấp " + ISSUE_DATE.format(certificate.issuedOn()));
                y = paragraph(content, font, 10, y - 6, "Mã xác minh " + certificate.verificationCode());
                content.setNonStrokingColor(0.29f, 0.17f, 0.7f);
                float bottom = paragraph(content, font, 10, y - 16, verificationUrl);
                var link = new PDAnnotationLink();
                link.setRectangle(new PDRectangle(LEFT, bottom + 5, WIDTH, y - bottom - 8));
                var action = new PDActionURI();
                action.setURI(verificationUrl);
                link.setAction(action);
                page.getAnnotations().add(link);
            }
            document.save(bytes);
            return bytes.toByteArray();
        }
    }

    private float paragraph(PDPageContentStream content, PDType0Font font, int size, float y, String input)
            throws IOException {
        String value = Normalizer.normalize(input, Normalizer.Form.NFC).replaceAll("[\\s\\p{Cntrl}]+", " ").strip();
        var line = new StringBuilder();
        float width = 0;
        for (int offset = 0; offset < value.length();) {
            int codepoint = value.codePointAt(offset);
            String glyph = Character.toString(codepoint);
            offset += Character.charCount(codepoint);
            float glyphWidth;
            try {
                glyphWidth = font.getStringWidth(glyph) * size / 1000;
            } catch (IllegalArgumentException noGlyph) {
                glyph = "□";
                glyphWidth = font.getStringWidth(glyph) * size / 1000;
            }
            if (width + glyphWidth > WIDTH) {
                draw(content, font, size, y, line.toString());
                y -= size + 7;
                line.setLength(0);
                width = 0;
            }
            line.append(glyph);
            width += glyphWidth;
        }
        draw(content, font, size, y, line.toString());
        return y - size - 7;
    }

    private void draw(PDPageContentStream content, PDType0Font font, int size, float y, String line) throws IOException {
        content.beginText();
        content.setFont(font, size);
        content.newLineAtOffset(LEFT, y);
        content.showText(line);
        content.endText();
    }
}
