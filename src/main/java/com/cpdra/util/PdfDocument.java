package com.cpdra.util;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.zip.Deflater;

/**
 * A small PDF 1.4 writer: pages, text in the built-in Helvetica fonts, filled rectangles, lines and images.
 * Written from the PDF specification (ISO 32000) so the project needs no PDF library.
 *
 * <p>Coordinates are in points (1/72 inch) with the origin at the TOP-left, like Swing; the writer flips them
 * to PDF's bottom-left origin. Text is real text (selectable, searchable); images are stored losslessly
 * (Flate-compressed RGB). Characters outside the PDF's WinAnsi encoding are replaced by close ASCII
 * equivalents ("->" for an arrow, "-" for dashes).
 */
public final class PdfDocument {

    public static final float A4_WIDTH = 595.28f;
    public static final float A4_HEIGHT = 841.89f;

    /** Helvetica glyph widths for characters 32..126, in 1/1000 em (from the standard Adobe font metrics). */
    private static final int[] HELVETICA = {
            278, 278, 355, 556, 556, 889, 667, 191, 333, 333, 389, 584, 278, 333, 278, 278,
            556, 556, 556, 556, 556, 556, 556, 556, 556, 556, 278, 278, 584, 584, 584, 556,
            1015, 667, 667, 722, 722, 667, 611, 778, 722, 278, 500, 667, 556, 833, 722, 778,
            667, 778, 722, 667, 611, 722, 667, 944, 667, 667, 611, 278, 278, 278, 469, 556,
            333, 556, 556, 500, 556, 556, 278, 556, 556, 222, 222, 500, 222, 833, 556, 556,
            556, 556, 333, 500, 278, 556, 500, 722, 500, 500, 500, 334, 260, 334, 584};

    private final float width;
    private final float height;
    private final List<StringBuilder> pages = new ArrayList<>();
    private final List<byte[]> images = new ArrayList<>();     // compressed RGB
    private final List<int[]> imageSizes = new ArrayList<>();
    private final String title;

    public PdfDocument(String title) {
        this(title, A4_WIDTH, A4_HEIGHT);
    }

    public PdfDocument(String title, float width, float height) {
        this.title = title;
        this.width = width;
        this.height = height;
    }

    public float getWidth() { return width; }
    public float getHeight() { return height; }
    public int getPageCount() { return pages.size(); }

    private int currentPage = -1;

    /** Starts a new page; later drawing goes onto it. */
    public void newPage() {
        pages.add(new StringBuilder());
        currentPage = pages.size() - 1;
    }

    /** Switches drawing to an existing page (0-based), e.g. to add "page x of y" footers at the end. */
    public void setPage(int index) {
        if (index < 0 || index >= pages.size()) throw new IndexOutOfBoundsException("no page " + index);
        currentPage = index;
    }

    private StringBuilder page() {
        if (pages.isEmpty()) newPage();
        return pages.get(currentPage);
    }

    /** Text with its baseline at y. */
    public void text(float x, float y, String text, float size, boolean bold, Color color) {
        page().append(String.format(Locale.ROOT, "BT %s /%s %s Tf %s %s Td (%s) Tj ET\n",
                fill(color), bold ? "F2" : "F1", num(size), num(x), num(height - y), escape(text)));
    }

    public void rect(float x, float y, float w, float h, Color fill) {
        page().append(String.format(Locale.ROOT, "%s %s %s %s %s re f\n", fill(fill), num(x), num(height - y - h), num(w), num(h)));
    }

    public void line(float x1, float y1, float x2, float y2, float lineWidth, Color color) {
        page().append(String.format(Locale.ROOT, "%s %s w %s %s m %s %s l S\n", stroke(color), num(lineWidth),
                num(x1), num(height - y1), num(x2), num(height - y2)));
    }

    /** Places an image with its top-left corner at (x, y), scaled to w x h points. */
    public void image(BufferedImage img, float x, float y, float w, float h) {
        int index = addImage(img);
        page().append(String.format(Locale.ROOT, "q %s 0 0 %s %s %s cm /Im%d Do Q\n",
                num(w), num(h), num(x), num(height - y - h), index));
    }

    private int addImage(BufferedImage img) {
        int w = img.getWidth();
        int h = img.getHeight();
        byte[] rgb = new byte[w * h * 3];
        int i = 0;
        for (int yy = 0; yy < h; yy++) {
            for (int xx = 0; xx < w; xx++) {
                int p = img.getRGB(xx, yy);
                rgb[i++] = (byte) (p >> 16);
                rgb[i++] = (byte) (p >> 8);
                rgb[i++] = (byte) p;
            }
        }
        images.add(deflate(rgb));
        imageSizes.add(new int[]{w, h});
        return images.size() - 1;
    }

    /** Width of a text in points, for wrapping and right-aligning. */
    public static float textWidth(String text, float size, boolean bold) {
        String s = toWinAnsi(text);
        float units = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            units += c >= 32 && c <= 126 ? HELVETICA[c - 32] : 556;
        }
        return units * size / 1000f * (bold ? 1.07f : 1f);   // bold Helvetica is slightly wider
    }

    /** Splits text into lines that fit {@code maxWidth}; very long words are cut. */
    public static List<String> wrap(String text, float size, boolean bold, float maxWidth) {
        List<String> lines = new ArrayList<>();
        for (String paragraph : (text == null ? "" : text).split("\n", -1)) {
            StringBuilder line = new StringBuilder();
            for (String word : paragraph.split(" ")) {
                String candidate = line.length() == 0 ? word : line + " " + word;
                if (textWidth(candidate, size, bold) <= maxWidth) {
                    line.setLength(0);
                    line.append(candidate);
                    continue;
                }
                if (line.length() > 0) lines.add(line.toString());
                line.setLength(0);
                String w = word;
                while (textWidth(w, size, bold) > maxWidth && w.length() > 1) {   // a single word wider than the column
                    int cut = w.length();
                    while (cut > 1 && textWidth(w.substring(0, cut), size, bold) > maxWidth) cut--;
                    lines.add(w.substring(0, cut));
                    w = w.substring(cut);
                }
                line.append(w);
            }
            lines.add(line.toString());
        }
        return lines;
    }

    /** The finished file. */
    public byte[] toBytes() {
        if (pages.isEmpty()) newPage();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        List<Integer> offsets = new ArrayList<>();
        write(out, "%PDF-1.4\n%âãÏÓ\n");

        int pageCount = pages.size();
        int firstPage = 6;                       // 1 catalog, 2 pages, 3-4 fonts, 5 info
        int firstImage = firstPage + 2 * pageCount;

        StringBuilder kids = new StringBuilder();
        for (int i = 0; i < pageCount; i++) kids.append(firstPage + 2 * i).append(" 0 R ");
        StringBuilder xobjects = new StringBuilder();
        for (int i = 0; i < images.size(); i++) xobjects.append("/Im").append(i).append(' ').append(firstImage + i).append(" 0 R ");
        String resources = "<< /Font << /F1 3 0 R /F2 4 0 R >> /XObject << " + xobjects + ">> >>";

        object(out, offsets, 1, "<< /Type /Catalog /Pages 2 0 R >>");
        object(out, offsets, 2, "<< /Type /Pages /Kids [ " + kids + "] /Count " + pageCount + " >>");
        object(out, offsets, 3, "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>");
        object(out, offsets, 4, "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica-Bold /Encoding /WinAnsiEncoding >>");
        object(out, offsets, 5, "<< /Title (" + escape(title) + ") /Producer (Cross-Project Dependency Risk Analyser) >>");
        for (int i = 0; i < pageCount; i++) {
            int pageObj = firstPage + 2 * i;
            object(out, offsets, pageObj, "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 " + num(width) + " " + num(height)
                    + "] /Resources " + resources + " /Contents " + (pageObj + 1) + " 0 R >>");
            byte[] content = deflate(pages.get(i).toString().getBytes(StandardCharsets.ISO_8859_1));
            stream(out, offsets, pageObj + 1, "<< /Length " + content.length + " /Filter /FlateDecode >>", content);
        }
        for (int i = 0; i < images.size(); i++) {
            int[] size = imageSizes.get(i);
            stream(out, offsets, firstImage + i, "<< /Type /XObject /Subtype /Image /Width " + size[0] + " /Height " + size[1]
                    + " /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /FlateDecode /Length " + images.get(i).length + " >>",
                    images.get(i));
        }

        int xref = out.size();
        int count = offsets.size() + 1;
        StringBuilder x = new StringBuilder("xref\n0 " + count + "\n0000000000 65535 f \n");
        for (int off : offsets) x.append(String.format(Locale.ROOT, "%010d 00000 n \n", off));
        x.append("trailer\n<< /Size ").append(count).append(" /Root 1 0 R /Info 5 0 R >>\nstartxref\n").append(xref).append("\n%%EOF\n");
        write(out, x.toString());
        return out.toByteArray();
    }

    // ------------------------------------------------------------------ helpers

    private static void object(ByteArrayOutputStream out, List<Integer> offsets, int number, String body) {
        expect(offsets, number);
        offsets.add(out.size());
        write(out, number + " 0 obj\n" + body + "\nendobj\n");
    }

    private static void stream(ByteArrayOutputStream out, List<Integer> offsets, int number, String dict, byte[] data) {
        expect(offsets, number);
        offsets.add(out.size());
        write(out, number + " 0 obj\n" + dict + "\nstream\n");
        out.writeBytes(data);
        write(out, "\nendstream\nendobj\n");
    }

    private static void expect(List<Integer> offsets, int number) {
        if (offsets.size() + 1 != number) throw new IllegalStateException("objects must be written in order");
    }

    private static void write(ByteArrayOutputStream out, String s) {
        out.writeBytes(s.getBytes(StandardCharsets.ISO_8859_1));
    }

    private static byte[] deflate(byte[] data) {
        Deflater d = new Deflater(Deflater.BEST_COMPRESSION);
        d.setInput(data);
        d.finish();
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(64, data.length / 4));
        byte[] buf = new byte[65536];
        while (!d.finished()) out.write(buf, 0, d.deflate(buf));
        d.end();
        return out.toByteArray();
    }

    private static String fill(Color c) {
        return String.format(Locale.ROOT, "%.3f %.3f %.3f rg", c.getRed() / 255f, c.getGreen() / 255f, c.getBlue() / 255f);
    }

    private static String stroke(Color c) {
        return String.format(Locale.ROOT, "%.3f %.3f %.3f RG", c.getRed() / 255f, c.getGreen() / 255f, c.getBlue() / 255f);
    }

    private static String num(float f) {
        return String.format(Locale.ROOT, "%.2f", f);
    }

    /** Text for a PDF string: WinAnsi characters only, with ( ) \ escaped. */
    static String escape(String text) {
        String s = toWinAnsi(text);
        StringBuilder b = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '(' || c == ')' || c == '\\') b.append('\\');
            b.append(c);
        }
        return b.toString();
    }

    /** Replaces characters the built-in fonts cannot show. Latin-1 letters (é, ü...) are kept. */
    static String toWinAnsi(String text) {
        if (text == null) return "";
        StringBuilder b = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '→': b.append("->"); break;
                case '←': b.append("<-"); break;
                case '–': case '—': case '−': b.append('-'); break;
                case '‘': case '’': b.append('\''); break;
                case '“': case '”': b.append('"'); break;
                case '…': b.append("..."); break;
                case '≤': b.append("<="); break;
                case '≥': b.append(">="); break;
                case '•': case '·': b.append('·'); break;
                case '\t': b.append("    "); break;
                default:
                    if ((c >= 32 && c <= 126) || (c >= 0xA0 && c <= 0xFF)) b.append(c);
                    else if (!Character.isISOControl(c)) b.append('?');
            }
        }
        return b.toString();
    }
}
