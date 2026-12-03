package com.lifecontrol.api.salesorder.service;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.ChecksumException;
import com.google.zxing.FormatException;
import com.google.zxing.NotFoundException;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import java.util.regex.Pattern;

/**
 * Reads one of this endpoint's SVGs back as the string its QR encodes.
 *
 * <p><b>Why a decoder instead of a golden image.</b> A golden file would pass on a renderer that emitted the same
 * bytes for every sale and would fail on a zxing upgrade that changed nothing the contract promises. Decoding the
 * answer asserts the only thing the ticket promises: that a reader pointed at this image gets that URL. The decoder
 * is {@code zxing}'s own — {@code core} ships it, so this is a second user of the dependency the renderer already
 * has and not a second dependency.</p>
 *
 * <p><b>How the SVG becomes pixels.</b> The renderer states its grid in modules ({@code viewBox}) and writes one
 * path segment per horizontal run of dark modules, which is everything this probe needs: the runs rebuild the
 * boolean grid, each module becomes a {@value #MODULE_PIXELS}-pixel square, and the quiet zone is already part of the
 * grid because the renderer asks zxing for it. Nothing is inferred from the file's size, its styling or its text.</p>
 *
 * <p>It is a fixture, so it fails loudly: an answer with no {@code viewBox}, with a run outside the grid, or one a
 * QR reader cannot decode raises {@link IllegalStateException} naming which of those happened. A probe that answered
 * {@code null} or an empty string would let a broken renderer read as a passing case.</p>
 */
public final class ClaimQrProbe {

    /** The square every module is drawn as, so the binarizer has a block to work with. */
    private static final int MODULE_PIXELS = 4;

    /** The module grid the renderer states, in modules rather than in pixels. */
    private static final Pattern VIEW_BOX = Pattern.compile("viewBox=\"0 0 (\\d+) (\\d+)\"");

    /** One horizontal run of dark modules, the shape the renderer writes instead of a rectangle per module. */
    private static final Pattern DARK_RUN = Pattern.compile("M(\\d+) (\\d+)h(\\d+)v1H\\1z");

    private static final int BLACK = 0xFF000000;

    private static final int WHITE = 0xFFFFFFFF;

    private ClaimQrProbe() {}

    /**
     * The string the QR in an SVG encodes, read with {@code zxing}'s own reader.
     *
     * @param svg the document the endpoint answered
     * @return the payload a reader gets from the image
     * @throws IllegalStateException when the document states no module grid, carries a run outside it, or does not
     *     decode as a QR
     */
    public static String payloadOf(String svg) {
        var dark = modulesOf(svg);
        var modules = dark.length;
        var pixelsAcross = modules * MODULE_PIXELS;
        var pixels = new int[pixelsAcross * pixelsAcross];
        for (var row = 0; row < modules; row++) {
            for (var column = 0; column < modules; column++) {
                var color = dark[row][column] ? BLACK : WHITE;
                for (var dy = 0; dy < MODULE_PIXELS; dy++) {
                    for (var dx = 0; dx < MODULE_PIXELS; dx++) {
                        pixels[(row * MODULE_PIXELS + dy) * pixelsAcross + column * MODULE_PIXELS + dx] = color;
                    }
                }
            }
        }

        var bitmap = new BinaryBitmap(new HybridBinarizer(new RGBLuminanceSource(pixelsAcross, pixelsAcross, pixels)));
        try {
            return new QRCodeReader().decode(bitmap).getText();
        } catch (NotFoundException | ChecksumException | FormatException undecodable) {
            throw new IllegalStateException(
                    "The image is not a QR a reader can decode, so a printed ticket would open nothing: "
                            + undecodable.getClass().getSimpleName(),
                    undecodable);
        }
    }

    /** The module grid the SVG's dark runs describe. */
    private static boolean[][] modulesOf(String svg) {
        var viewBox = VIEW_BOX.matcher(svg);
        if (!viewBox.find()) {
            throw new IllegalStateException("The answer states no module grid: no viewBox in modules was found");
        }
        var columns = Integer.parseInt(viewBox.group(1));
        var rows = Integer.parseInt(viewBox.group(2));
        var dark = new boolean[rows][columns];

        var runs = DARK_RUN.matcher(svg);
        while (runs.find()) {
            var column = Integer.parseInt(runs.group(1));
            var row = Integer.parseInt(runs.group(2));
            var length = Integer.parseInt(runs.group(3));
            if (row >= rows || column + length > columns) {
                throw new IllegalStateException("The answer writes a dark run outside its own grid, at row " + row
                        + " column " + column + " length " + length + " of " + rows + "x" + columns);
            }
            for (var module = column; module < column + length; module++) {
                dark[row][module] = true;
            }
        }
        return dark;
    }
}
