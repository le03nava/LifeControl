package com.lifecontrol.api.salesorder.service;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import java.util.EnumMap;

/**
 * Renders a QR as SVG, from the {@code BitMatrix} zxing answers and with the paths written here.
 *
 * <p>It is the image half of {@code T8} of {@code odd/tasks/sale-receiver-at-issue.md}: the API owns the QR
 * because the URL it encodes is the server's to choose, and it answers {@code image/svg+xml} because a ticket is
 * printed — a vector scales to whatever the printer's resolution is without resampling, which a PNG of a fixed
 * module size cannot promise.</p>
 *
 * <p><b>Why the paths are written here and not by a library.</b> {@code zxing-javase} renders through
 * {@code BufferedImage} and {@code ImageIO}, which answers a raster format this endpoint does not serve; the
 * {@code core} artifact stops at the {@link BitMatrix}, which is exactly the information an SVG needs — dark or
 * light, per module. Writing it here is a few lines and leaves one artifact on the classpath.</p>
 *
 * <p><b>One unit is one module, and the quiet zone is part of the grid.</b> The {@code viewBox} is the matrix's own
 * size in modules, so the image has no resolution of its own: a renderer at 1:1 is the module grid and a printer at
 * 600 dpi draws each module at 600/module-count of an inch. The four light modules the spec requires on every side
 * are inside that grid — {@code BitMatrix} states them via the {@code MARGIN} hint — so no consumer has to remember
 * to add a border, and the coordinates in the paths are the QR's own.</p>
 *
 * <p><b>Deterministic on purpose.</b> The same payload renders the same bytes: the error correction level, the
 * quiet zone and zxing's version and mask selection are stated once here and none of them depends on time, locale
 * or the environment. That is what lets a caller assert a reprinted ticket is the same ticket without holding a
 * golden image.</p>
 *
 * <p><b>What this renderer does not do.</b> It embeds no external resource, no font and no text, so the image
 * carries nothing but its modules. It states no {@code width}/{@code height} in pixels: a consumer that wants a
 * size scales the vector, and {@code shape-rendering="crispEdges"} tells the renderer to keep module edges hard
 * instead of antialiasing them into unreadable grey. And it will not invent an image for a payload that does not
 * fit: {@link ErrorCorrectionLevel#M} carries at most 2331 bytes, and a payload beyond that raises
 * {@link IllegalStateException} — a misconfigured base URL that long is a deployment error that has to be visible,
 * because a ticket silently printed without its claim block is the failure this whole slice exists to remove.</p>
 */
public final class ClaimQrSvg {

    /** The spec's minimum quiet zone, in modules, on every side of the code. */
    private static final int QUIET_ZONE_MODULES = 4;

    /**
     * The error correction level every ticket uses: it recovers about 15% of a damaged code, which is the usual
     * choice for something printed and handled, and it is stated once so a regenerated ticket is byte-identical.
     */
    private static final ErrorCorrectionLevel ERROR_CORRECTION = ErrorCorrectionLevel.M;

    private static final String XML_DECLARATION = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>";

    private ClaimQrSvg() {}

    /**
     * The SVG for a payload.
     *
     * @param payload the exact string the QR encodes, which is the whole of what a reader gets back
     * @return a complete SVG document, with the quiet zone and one unit per module
     * @throws IllegalStateException when the payload cannot be encoded at this error correction level
     */
    public static String render(String payload) {
        var matrix = encode(payload);
        var size = matrix.getWidth();

        var svg = new StringBuilder(size * size);
        svg.append(XML_DECLARATION)
                .append('\n')
                .append("<svg xmlns=\"http://www.w3.org/2000/svg\" version=\"1.1\" viewBox=\"0 0 ")
                .append(size)
                .append(' ')
                .append(size)
                .append("\" shape-rendering=\"crispEdges\">")
                // An explicit white field, because a QR printed on a transparent background is unreadable on
                // anything but white paper — and the ticket's paper is the caller's choice, not this endpoint's.
                .append("<rect width=\"")
                .append(size)
                .append("\" height=\"")
                .append(size)
                .append("\" fill=\"#ffffff\"/>")
                .append("<path fill=\"#000000\" d=\"");
        appendDarkRuns(svg, matrix);
        return svg.append("\"/></svg>\n").toString();
    }

    /**
     * Appends one path segment per horizontal run of dark modules.
     *
     * <p>A rectangle per module is the obvious rendering and it is roughly an order of magnitude larger: a version
     * 5 code at level M is 37×37 modules, of which about half are dark, while the runs those modules form are in
     * the low hundreds. Row-major order is what makes the output stable.</p>
     *
     * @param svg the document being built
     * @param matrix the modules, quiet zone included
     */
    private static void appendDarkRuns(StringBuilder svg, BitMatrix matrix) {
        var size = matrix.getWidth();
        for (var row = 0; row < size; row++) {
            var column = 0;
            while (column < size) {
                if (!matrix.get(column, row)) {
                    column++;
                    continue;
                }
                var start = column;
                while (column < size && matrix.get(column, row)) {
                    column++;
                }
                // `h` and `v` are relative and `H` returns to the start, so a run is one closed rectangle.
                svg.append('M')
                        .append(start)
                        .append(' ')
                        .append(row)
                        .append('h')
                        .append(column - start)
                        .append("v1H")
                        .append(start)
                        .append('z');
            }
        }
    }

    /** The module grid, encoded at the smallest version that holds the payload. */
    private static BitMatrix encode(String payload) {
        var hints = new EnumMap<EncodeHintType, Object>(EncodeHintType.class);
        hints.put(EncodeHintType.CHARACTER_SET, "UTF-8");
        hints.put(EncodeHintType.ERROR_CORRECTION, ERROR_CORRECTION);
        hints.put(EncodeHintType.MARGIN, QUIET_ZONE_MODULES);
        try {
            // A requested size of 0 × 0 asks for the smallest grid that holds the payload: one matrix cell per
            // module, which is the only size this renderer wants because its viewBox states the modules.
            return new QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, 0, 0, hints);
        } catch (WriterException unencodable) {
            throw new IllegalStateException(
                    "The ticket's claim URL does not fit a QR at error correction level " + ERROR_CORRECTION + ": "
                            + payload.length() + " characters",
                    unencodable);
        }
    }
}
