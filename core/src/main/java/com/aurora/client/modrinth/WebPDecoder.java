package com.aurora.client.modrinth;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.Arrays;

/**
 * Self-contained pure-Java WebP decoder (VP8 lossy keyframe per RFC 6386,
 * VP8L lossless per RFC 9649, and VP8X/ALPH extended container with alpha).
 * Replaces six bundled TwelveMonkeys JARs (~500 KiB) for Modrinth pack icons.
 */
final class WebPDecoder {
    private WebPDecoder() {}

    static boolean isWebP(byte[] b) {
        return b != null && b.length >= 12
                && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F'
                && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P';
    }

    static BufferedImage decode(byte[] data, int maxDim) throws IOException {
        if (!isWebP(data)) throw new IOException("Not a WebP image");
        int riffSize = u32le(data, 4);
        int end = (int) Math.min(data.length, 8L + Integer.toUnsignedLong(riffSize));
        int pos = 12;

        byte[] alphPayload = null;
        int alphOff = 0, alphLen = 0;

        while (pos + 8 <= end) {
            int fourcc = u32be(data, pos);
            int chunkLen = u32le(data, pos + 4);
            if (chunkLen < 0 || pos + 8L + chunkLen > data.length) {
                throw new IOException("Truncated WebP chunk");
            }
            int body = pos + 8;
            if (fourcc == FOURCC_VP8X) {
                if (chunkLen < 10) throw new IOException("Invalid VP8X chunk");
                int w = 1 + u24le(data, body + 4);
                int h = 1 + u24le(data, body + 7);
                checkDims(w, h, maxDim);
            } else if (fourcc == FOURCC_ALPH) {
                alphPayload = data;
                alphOff = body;
                alphLen = chunkLen;
            } else if (fourcc == FOURCC_VP8L) {
                return decodeVp8lImage(data, body, chunkLen, maxDim);
            } else if (fourcc == FOURCC_VP8) {
                BufferedImage img = decodeVp8Image(data, body, chunkLen, maxDim);
                if (alphPayload != null) applyAlpha(img, alphPayload, alphOff, alphLen);
                return img;
            } else if (fourcc == FOURCC_ANMF && chunkLen > 16) {
                // First animation frame fallback: scan sub-chunks starting at offset 16.
                return decodeSubChunks(data, body + 16, body + chunkLen, maxDim);
            }
            pos = body + chunkLen + (chunkLen & 1);
        }
        throw new IOException("No image chunk found in WebP");
    }

    private static BufferedImage decodeSubChunks(byte[] data, int pos, int end, int maxDim) throws IOException {
        byte[] alphPayload = null;
        int alphOff = 0, alphLen = 0;
        while (pos + 8 <= end) {
            int fourcc = u32be(data, pos);
            int chunkLen = u32le(data, pos + 4);
            if (chunkLen < 0 || pos + 8L + chunkLen > end) break;
            int body = pos + 8;
            if (fourcc == FOURCC_ALPH) {
                alphPayload = data;
                alphOff = body;
                alphLen = chunkLen;
            } else if (fourcc == FOURCC_VP8L) {
                return decodeVp8lImage(data, body, chunkLen, maxDim);
            } else if (fourcc == FOURCC_VP8) {
                BufferedImage img = decodeVp8Image(data, body, chunkLen, maxDim);
                if (alphPayload != null) applyAlpha(img, alphPayload, alphOff, alphLen);
                return img;
            }
            pos = body + chunkLen + (chunkLen & 1);
        }
        throw new IOException("No frame image in WebP ANMF");
    }

    private static final int FOURCC_VP8  = 0x56503820;
    private static final int FOURCC_VP8L = 0x5650384C;
    private static final int FOURCC_VP8X = 0x56503858;
    private static final int FOURCC_ALPH = 0x414C5048;
    private static final int FOURCC_ANMF = 0x414E4D46;

    private static void checkDims(int w, int h, int maxDim) throws IOException {
        if (w < 1 || h < 1 || w > maxDim || h > maxDim) {
            throw new IOException("Icon dimensions exceed limit: " + w + "x" + h);
        }
    }

    private static int u32le(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8) | ((b[o + 2] & 0xFF) << 16) | ((b[o + 3] & 0xFF) << 24);
    }

    private static int u24le(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8) | ((b[o + 2] & 0xFF) << 16);
    }

    private static int u32be(byte[] b, int o) {
        return ((b[o] & 0xFF) << 24) | ((b[o + 1] & 0xFF) << 16) | ((b[o + 2] & 0xFF) << 8) | (b[o + 3] & 0xFF);
    }

    private static void applyAlpha(BufferedImage img, byte[] data, int off, int len) throws IOException {
        if (len < 1) throw new IOException("Empty ALPH chunk");
        int header = data[off] & 0xFF;
        int compression = header & 0x03;
        int filter = (header >> 2) & 0x03;
        int w = img.getWidth(), h = img.getHeight();
        byte[] alpha = new byte[w * h];
        if (compression == 0) {
            if (len - 1 < w * h) throw new IOException("Truncated raw ALPH plane");
            System.arraycopy(data, off + 1, alpha, 0, w * h);
        } else if (compression == 1) {
            Vp8lBitReader br = new Vp8lBitReader(data, off + 1, off + len);
            int[] argb = decodeVp8lBody(br, w, h, true);
            for (int i = 0; i < w * h; i++) alpha[i] = (byte) ((argb[i] >>> 8) & 0xFF);
        } else {
            throw new IOException("Unsupported ALPH compression: " + compression);
        }
        if (filter == 1) {
            for (int y = 0; y < h; y++) {
                int row = y * w;
                if (y > 0) alpha[row] = (byte) ((alpha[row] & 0xFF) + (alpha[row - w] & 0xFF));
                for (int x = 1; x < w; x++) alpha[row + x] = (byte) ((alpha[row + x] & 0xFF) + (alpha[row + x - 1] & 0xFF));
            }
        } else if (filter == 2) {
            for (int x = 1; x < w; x++) alpha[x] = (byte) ((alpha[x] & 0xFF) + (alpha[x - 1] & 0xFF));
            for (int y = 1; y < h; y++) {
                int row = y * w;
                for (int x = 0; x < w; x++) alpha[row + x] = (byte) ((alpha[row + x] & 0xFF) + (alpha[row - w + x] & 0xFF));
            }
        } else if (filter == 3) {
            for (int x = 1; x < w; x++) alpha[x] = (byte) ((alpha[x] & 0xFF) + (alpha[x - 1] & 0xFF));
            for (int y = 1; y < h; y++) {
                int row = y * w;
                alpha[row] = (byte) ((alpha[row] & 0xFF) + (alpha[row - w] & 0xFF));
                for (int x = 1; x < w; x++) {
                    int a = alpha[row + x - 1] & 0xFF;
                    int b = alpha[row - w + x] & 0xFF;
                    int c = alpha[row - w + x - 1] & 0xFF;
                    int p = Math.max(0, Math.min(255, a + b - c));
                    alpha[row + x] = (byte) ((alpha[row + x] & 0xFF) + p);
                }
            }
        }
        int[] pixels = new int[w * h];
        img.getRGB(0, 0, w, h, pixels, 0, w);
        for (int i = 0; i < pixels.length; i++) {
            pixels[i] = ((alpha[i] & 0xFF) << 24) | (pixels[i] & 0x00FFFFFF);
        }
        img.setRGB(0, 0, w, h, pixels, 0, w);
    }

    // =========================================================================
    //  VP8L Lossless Decoder (RFC 9649)
    // =========================================================================

    private static final class Vp8lBitReader {
        private final byte[] data;
        private int pos;
        private final int end;
        private long buf;
        private int bits;

        Vp8lBitReader(byte[] data, int off, int end) {
            this.data = data;
            this.pos = off;
            this.end = end;
        }

        void refill() {
            while (bits <= 56 && pos < end) {
                buf |= (long) (data[pos++] & 0xFF) << bits;
                bits += 8;
            }
        }

        int readBits(int n) throws IOException {
            if (n == 0) return 0;
            if (bits < n) {
                refill();
                if (bits < n) throw new IOException("Unexpected EOF in VP8L stream");
            }
            int v = (int) (buf & ((1L << n) - 1L));
            buf >>>= n;
            bits -= n;
            return v;
        }

        int peekBits(int n) {
            if (bits < n) refill();
            return (int) (buf & ((1L << n) - 1L));
        }

        void consume(int n) {
            buf >>>= n;
            bits -= n;
        }
    }

    private static final class PrefixCode {
        private static final int MAX_BITS = 15;
        private static final int TABLE_BITS = 8;
        private static final int TABLE_MASK = (1 << TABLE_BITS) - 1;
        private final int singleSymbol;
        private final int[] fastSym;
        private final int[] fastLen;
        private final int[] slowCodes;
        private final int[] slowLens;
        private final int[] slowSyms;
        private final int slowCount;

        private PrefixCode(int singleSymbol) {
            this.singleSymbol = singleSymbol;
            this.fastSym = null;
            this.fastLen = null;
            this.slowCodes = null;
            this.slowLens = null;
            this.slowSyms = null;
            this.slowCount = 0;
        }

        PrefixCode(int[] lengths) throws IOException {
            int maxLen = 0, nonZero = 0, lastSym = 0;
            for (int i = 0; i < lengths.length; i++) {
                int l = lengths[i];
                if (l > 0) {
                    if (l > MAX_BITS) throw new IOException("VP8L code length > 15");
                    if (l > maxLen) maxLen = l;
                    nonZero++;
                    lastSym = i;
                }
            }
            if (nonZero == 0) {
                this.singleSymbol = 0;
                this.fastSym = null; this.fastLen = null;
                this.slowCodes = null; this.slowLens = null; this.slowSyms = null; this.slowCount = 0;
                return;
            }
            if (nonZero == 1) {
                this.singleSymbol = lastSym;
                this.fastSym = null; this.fastLen = null;
                this.slowCodes = null; this.slowLens = null; this.slowSyms = null; this.slowCount = 0;
                return;
            }
            this.singleSymbol = -1;
            int[] blCount = new int[MAX_BITS + 1];
            for (int l : lengths) if (l > 0) blCount[l]++;
            int[] nextCode = new int[MAX_BITS + 1];
            int code = 0;
            for (int b = 1; b <= MAX_BITS; b++) {
                code = (code + blCount[b - 1]) << 1;
                nextCode[b] = code;
            }
            this.fastSym = new int[1 << TABLE_BITS];
            this.fastLen = new int[1 << TABLE_BITS];
            int slowCap = 0;
            for (int b = TABLE_BITS + 1; b <= MAX_BITS; b++) slowCap += blCount[b];
            this.slowCodes = new int[slowCap];
            this.slowLens = new int[slowCap];
            this.slowSyms = new int[slowCap];
            int si = 0;
            for (int sym = 0; sym < lengths.length; sym++) {
                int len = lengths[sym];
                if (len == 0) continue;
                int c = nextCode[len]++;
                int rev = reverseBits(c, len);
                if (len <= TABLE_BITS) {
                    int step = 1 << len;
                    for (int idx = rev; idx < (1 << TABLE_BITS); idx += step) {
                        fastSym[idx] = sym;
                        fastLen[idx] = len;
                    }
                } else {
                    slowCodes[si] = rev;
                    slowLens[si] = len;
                    slowSyms[si] = sym;
                    si++;
                }
            }
            this.slowCount = si;
        }

        private static int reverseBits(int v, int len) {
            return Integer.reverse(v) >>> (32 - len);
        }

        int read(Vp8lBitReader br) throws IOException {
            if (singleSymbol >= 0) return singleSymbol;
            int peek = br.peekBits(MAX_BITS);
            int low = peek & TABLE_MASK;
            int len = fastLen[low];
            if (len > 0) {
                br.consume(len);
                return fastSym[low];
            }
            for (int i = 0; i < slowCount; i++) {
                int l = slowLens[i];
                if ((peek & ((1 << l) - 1)) == slowCodes[i]) {
                    br.consume(l);
                    return slowSyms[i];
                }
            }
            throw new IOException("Invalid VP8L prefix code");
        }
    }

    private static final int[] CODE_LENGTH_ORDER = {
            17, 18, 0, 1, 2, 3, 4, 5, 16, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15
    };

    private static final int[][] DISTANCE_MAP = {
            {0,1},{1,0},{1,1},{-1,1},{0,2},{2,0},{1,2},{-1,2},{2,1},{-2,1},{2,2},{-2,2},{0,3},{3,0},{1,3},{-1,3},
            {3,1},{-3,1},{2,3},{-2,3},{3,2},{-3,2},{0,4},{4,0},{1,4},{-1,4},{4,1},{-4,1},{3,3},{-3,3},{2,4},{-2,4},
            {4,2},{-4,2},{0,5},{3,4},{-3,4},{4,3},{-4,3},{5,0},{1,5},{-1,5},{5,1},{-5,1},{2,5},{-2,5},{5,2},{-5,2},
            {4,4},{-4,4},{3,5},{-3,5},{5,3},{-5,3},{0,6},{6,0},{1,6},{-1,6},{6,1},{-6,1},{2,6},{-2,6},{6,2},{-6,2},
            {4,5},{-4,5},{5,4},{-5,4},{3,6},{-3,6},{6,3},{-6,3},{0,7},{7,0},{1,7},{-1,7},{5,5},{-5,5},{7,1},{-7,1},
            {4,6},{-4,6},{6,4},{-6,4},{2,7},{-2,7},{7,2},{-7,2},{3,7},{-3,7},{7,3},{-7,3},{5,6},{-5,6},{6,5},{-6,5},
            {8,0},{4,7},{-4,7},{7,4},{-7,4},{8,1},{8,2},{6,6},{-6,6},{8,3},{5,7},{-5,7},{7,5},{-7,5},{8,4},{6,7},
            {-6,7},{7,6},{-7,6},{8,5},{7,7},{-7,7},{8,6},{8,7}
    };

    private static BufferedImage decodeVp8lImage(byte[] data, int off, int len, int maxDim) throws IOException {
        if (len < 5 || (data[off] & 0xFF) != 0x2F) throw new IOException("Invalid VP8L signature");
        Vp8lBitReader br = new Vp8lBitReader(data, off + 1, off + len);
        int w = br.readBits(14) + 1;
        int h = br.readBits(14) + 1;
        br.readBits(1); // alpha_is_used
        int ver = br.readBits(3);
        if (ver != 0) throw new IOException("Unsupported VP8L version: " + ver);
        checkDims(w, h, maxDim);
        int[] argb = decodeVp8lBody(br, w, h, true);
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        img.setRGB(0, 0, w, h, argb, 0, w);
        return img;
    }

    private record Vp8lTransform(int type, int bits, int width, int height, int[] data) {}

    private static int[] decodeVp8lBody(Vp8lBitReader br, int w, int h, boolean allowTransforms) throws IOException {
        Vp8lTransform[] transforms = new Vp8lTransform[4];
        int tCount = 0;
        int curW = w;
        if (allowTransforms) {
            while (br.readBits(1) == 1) {
                if (tCount >= 4) throw new IOException("Too many VP8L transforms");
                int type = br.readBits(2);
                if (type == 0 || type == 1) { // Predictor or Color
                    int bits = br.readBits(3) + 2;
                    int tw = subSampleSize(curW, bits);
                    int th = subSampleSize(h, bits);
                    int[] td = decodeVp8lBody(br, tw, th, false);
                    transforms[tCount++] = new Vp8lTransform(type, bits, tw, th, td);
                } else if (type == 2) { // Subtract Green
                    transforms[tCount++] = new Vp8lTransform(type, 0, 0, 0, null);
                } else { // Color Indexing (type == 3)
                    int tableSize = br.readBits(8) + 1;
                    int[] palette = decodeVp8lBody(br, tableSize, 1, false);
                    for (int i = 1; i < tableSize; i++) palette[i] = addPixels(palette[i], palette[i - 1]);
                    int bits = tableSize <= 2 ? 3 : tableSize <= 4 ? 2 : tableSize <= 16 ? 1 : 0;
                    int prevW = curW;
                    curW = subSampleSize(curW, bits);
                    transforms[tCount++] = new Vp8lTransform(type, bits, prevW, h, palette);
                }
            }
        }

        int colorCacheBits = 0;
        int[] colorCache = null;
        if (br.readBits(1) == 1) {
            colorCacheBits = br.readBits(4);
            if (colorCacheBits < 1 || colorCacheBits > 11) throw new IOException("Invalid VP8L color cache bits");
            colorCache = new int[1 << colorCacheBits];
        }

        int metaBits = 0;
        int metaW = 0;
        int[] metaImage = null;
        int numGroups = 1;
        if (allowTransforms && br.readBits(1) == 1) {
            metaBits = br.readBits(3) + 2;
            metaW = subSampleSize(curW, metaBits);
            int metaH = subSampleSize(h, metaBits);
            metaImage = decodeVp8lBody(br, metaW, metaH, false);
            int maxIdx = 0;
            for (int p : metaImage) {
                int idx = (p >>> 8) & 0xFFFF;
                if (idx > maxIdx) maxIdx = idx;
            }
            numGroups = maxIdx + 1;
        }

        int cacheSize = colorCacheBits > 0 ? (1 << colorCacheBits) : 0;
        int[] alphabetSizes = { 256 + 24 + cacheSize, 256, 256, 256, 40 };
        PrefixCode[][] groups = new PrefixCode[numGroups][5];
        for (int g = 0; g < numGroups; g++) {
            for (int k = 0; k < 5; k++) {
                groups[g][k] = readPrefixCode(br, alphabetSizes[k]);
            }
        }

        int[] pixels = new int[curW * h];
        int total = curW * h;
        int idx = 0;
        int colorCacheShift = 32 - colorCacheBits;
        while (idx < total) {
            PrefixCode[] codes;
            if (metaImage == null) {
                codes = groups[0];
            } else {
                int x = idx % curW;
                int y = idx / curW;
                int g = (metaImage[(y >> metaBits) * metaW + (x >> metaBits)] >>> 8) & 0xFFFF;
                codes = groups[g];
            }
            int sym = codes[0].read(br);
            if (sym < 256) {
                int r = codes[1].read(br);
                int b = codes[2].read(br);
                int a = codes[3].read(br);
                int argb = (a << 24) | (r << 16) | (sym << 8) | b;
                pixels[idx++] = argb;
                if (colorCache != null) colorCache[(0x1E35A7BD * argb) >>> colorCacheShift] = argb;
            } else if (sym < 280) {
                int length = decodeLz77Prefix(br, sym - 256);
                int distSym = codes[4].read(br);
                int distCode = decodeLz77Prefix(br, distSym);
                int dist = mapDistance(curW, distCode);
                if (dist > idx || idx + length > total) throw new IOException("VP8L LZ77 out of bounds");
                for (int i = 0; i < length; i++) {
                    int argb = pixels[idx - dist];
                    pixels[idx++] = argb;
                    if (colorCache != null) colorCache[(0x1E35A7BD * argb) >>> colorCacheShift] = argb;
                }
            } else {
                if (colorCache == null) throw new IOException("VP8L color cache symbol without cache");
                int argb = colorCache[sym - 280];
                pixels[idx++] = argb;
                colorCache[(0x1E35A7BD * argb) >>> colorCacheShift] = argb;
            }
        }

        // Apply inverse transforms in reverse order.
        for (int ti = tCount - 1; ti >= 0; ti--) {
            Vp8lTransform tr = transforms[ti];
            switch (tr.type) {
                case 0 -> inversePredictor(pixels, curW, h, tr.bits, tr.width, tr.data);
                case 1 -> inverseColorTransform(pixels, curW, h, tr.bits, tr.width, tr.data);
                case 2 -> inverseSubtractGreen(pixels);
                case 3 -> {
                    pixels = inverseColorIndex(pixels, curW, tr.width, h, tr.bits, tr.data);
                    curW = tr.width;
                }
            }
        }
        return pixels;
    }

    private static PrefixCode readPrefixCode(Vp8lBitReader br, int alphabetSize) throws IOException {
        if (br.readBits(1) == 1) { // Simple code length code
            int numSymbols = br.readBits(1) + 1;
            int isFirst8 = br.readBits(1);
            int sym0 = br.readBits(isFirst8 == 1 ? 8 : 1);
            if (numSymbols == 1) return new PrefixCode(sym0);
            int sym1 = br.readBits(8);
            int[] lens = new int[Math.max(alphabetSize, Math.max(sym0, sym1) + 1)];
            lens[sym0] = 1;
            lens[sym1] = 1;
            return new PrefixCode(lens);
        }
        int numCodeLens = br.readBits(4) + 4;
        int[] codeLenLens = new int[19];
        for (int i = 0; i < numCodeLens; i++) codeLenLens[CODE_LENGTH_ORDER[i]] = br.readBits(3);
        PrefixCode codeLenCode = new PrefixCode(codeLenLens);
        int remaining = alphabetSize;
        if (br.readBits(1) == 1) {
            int lenNbits = 2 + 2 * br.readBits(3);
            remaining = 2 + br.readBits(lenNbits);
        }
        int[] lengths = new int[alphabetSize];
        int prevNonZero = 8;
        int i = 0;
        while (i < alphabetSize && remaining-- > 0) {
            int s = codeLenCode.read(br);
            if (s < 16) {
                lengths[i++] = s;
                if (s != 0) prevNonZero = s;
            } else if (s == 16) {
                int rep = 3 + br.readBits(2);
                for (int r = 0; r < rep && i < alphabetSize; r++) lengths[i++] = prevNonZero;
            } else if (s == 17) {
                int rep = 3 + br.readBits(3);
                i = Math.min(alphabetSize, i + rep);
            } else if (s == 18) {
                int rep = 11 + br.readBits(7);
                i = Math.min(alphabetSize, i + rep);
            } else {
                throw new IOException("Invalid VP8L code-length symbol: " + s);
            }
        }
        return new PrefixCode(lengths);
    }

    private static int decodeLz77Prefix(Vp8lBitReader br, int prefix) throws IOException {
        if (prefix < 4) return prefix + 1;
        int extraBits = (prefix - 2) >> 1;
        int offset = (2 + (prefix & 1)) << extraBits;
        return offset + br.readBits(extraBits) + 1;
    }

    private static int mapDistance(int width, int code) {
        if (code > 120) return code - 120;
        int[] off = DISTANCE_MAP[code - 1];
        int d = off[0] + off[1] * width;
        return Math.max(1, d);
    }

    private static int subSampleSize(int size, int bits) {
        return (size + (1 << bits) - 1) >> bits;
    }

    private static int addPixels(int a, int b) {
        int a0 = ((a >>> 24) + (b >>> 24)) & 0xFF;
        int r0 = (((a >>> 16) & 0xFF) + ((b >>> 16) & 0xFF)) & 0xFF;
        int g0 = (((a >>> 8) & 0xFF) + ((b >>> 8) & 0xFF)) & 0xFF;
        int b0 = ((a & 0xFF) + (b & 0xFF)) & 0xFF;
        return (a0 << 24) | (r0 << 16) | (g0 << 8) | b0;
    }

    private static int avg2(int a, int b) {
        return (a & b) + (((a ^ b) & 0xFEFEFEFE) >>> 1);
    }

    private static int clampAddSubtractFull(int a, int b, int c) {
        int a0 = clamp255((a >>> 24) + (b >>> 24) - (c >>> 24));
        int r0 = clamp255(((a >>> 16) & 0xFF) + ((b >>> 16) & 0xFF) - ((c >>> 16) & 0xFF));
        int g0 = clamp255(((a >>> 8) & 0xFF) + ((b >>> 8) & 0xFF) - ((c >>> 8) & 0xFF));
        int b0 = clamp255((a & 0xFF) + (b & 0xFF) - (c & 0xFF));
        return (a0 << 24) | (r0 << 16) | (g0 << 8) | b0;
    }

    private static int clampAddSubtractHalf(int a, int b) {
        int a0 = clamp255((a >>> 24) + ((a >>> 24) - (b >>> 24)) / 2);
        int r0 = clamp255(((a >>> 16) & 0xFF) + (((a >>> 16) & 0xFF) - ((b >>> 16) & 0xFF)) / 2);
        int g0 = clamp255(((a >>> 8) & 0xFF) + (((a >>> 8) & 0xFF) - ((b >>> 8) & 0xFF)) / 2);
        int b0 = clamp255((a & 0xFF) + ((a & 0xFF) - (b & 0xFF)) / 2);
        return (a0 << 24) | (r0 << 16) | (g0 << 8) | b0;
    }

    private static int selectPredictor(int l, int t, int tl) {
        int pa = Math.abs((t >>> 24) - (tl >>> 24)) + Math.abs(((t >>> 16) & 0xFF) - ((tl >>> 16) & 0xFF))
                + Math.abs(((t >>> 8) & 0xFF) - ((tl >>> 8) & 0xFF)) + Math.abs((t & 0xFF) - (tl & 0xFF));
        int pb = Math.abs((l >>> 24) - (tl >>> 24)) + Math.abs(((l >>> 16) & 0xFF) - ((tl >>> 16) & 0xFF))
                + Math.abs(((l >>> 8) & 0xFF) - ((tl >>> 8) & 0xFF)) + Math.abs((l & 0xFF) - (tl & 0xFF));
        return pa <= pb ? l : t;
    }

    private static void inversePredictor(int[] px, int w, int h, int bits, int tw, int[] modes) {
        px[0] = addPixels(px[0], 0xFF000000);
        for (int x = 1; x < w; x++) px[x] = addPixels(px[x], px[x - 1]);
        for (int y = 1; y < h; y++) {
            int row = y * w;
            px[row] = addPixels(px[row], px[row - w]);
            int modeRow = (y >> bits) * tw;
            for (int x = 1; x < w; x++) {
                int mode = (modes[modeRow + (x >> bits)] >>> 8) & 0xFF;
                int l = px[row + x - 1];
                int t = px[row - w + x];
                int tl = px[row - w + x - 1];
                int tr = (x + 1 < w) ? px[row - w + x + 1] : px[row];
                int pred = switch (mode) {
                    case 0 -> 0xFF000000;
                    case 1 -> l;
                    case 2 -> t;
                    case 3 -> tr;
                    case 4 -> tl;
                    case 5 -> avg2(avg2(l, tr), t);
                    case 6 -> avg2(l, tl);
                    case 7 -> avg2(l, t);
                    case 8 -> avg2(tl, t);
                    case 9 -> avg2(t, tr);
                    case 10 -> avg2(avg2(l, tl), avg2(t, tr));
                    case 11 -> selectPredictor(l, t, tl);
                    case 12 -> clampAddSubtractFull(l, t, tl);
                    case 13 -> clampAddSubtractHalf(avg2(l, t), tl);
                    default -> 0xFF000000;
                };
                px[row + x] = addPixels(px[row + x], pred);
            }
        }
    }

    private static void inverseColorTransform(int[] px, int w, int h, int bits, int tw, int[] ct) {
        for (int y = 0; y < h; y++) {
            int row = y * w;
            int ctRow = (y >> bits) * tw;
            for (int x = 0; x < w; x++) {
                int c = ct[ctRow + (x >> bits)];
                int gToR = (byte) (c & 0xFF);
                int gToB = (byte) ((c >>> 8) & 0xFF);
                int rToB = (byte) ((c >>> 16) & 0xFF);
                int p = px[row + x];
                int g = (byte) ((p >>> 8) & 0xFF);
                int r = (((p >>> 16) & 0xFF) + ((gToR * g) >> 5)) & 0xFF;
                int b = ((p & 0xFF) + ((gToB * g) >> 5) + ((rToB * (byte) r) >> 5)) & 0xFF;
                px[row + x] = (p & 0xFF00FF00) | (r << 16) | b;
            }
        }
    }

    private static void inverseSubtractGreen(int[] px) {
        for (int i = 0; i < px.length; i++) {
            int p = px[i];
            int g = (p >>> 8) & 0xFF;
            int r = (((p >>> 16) & 0xFF) + g) & 0xFF;
            int b = ((p & 0xFF) + g) & 0xFF;
            px[i] = (p & 0xFF00FF00) | (r << 16) | b;
        }
    }

    private static int[] inverseColorIndex(int[] packed, int packedW, int origW, int h, int bits, int[] palette) {
        int[] out = new int[origW * h];
        int pLen = palette.length;
        if (bits == 0) {
            for (int i = 0; i < out.length; i++) {
                int idx = (packed[i] >>> 8) & 0xFF;
                out[i] = idx < pLen ? palette[idx] : 0;
            }
            return out;
        }
        int perPixel = 1 << bits;
        int shiftStep = 8 >> bits;
        int mask = (1 << shiftStep) - 1;
        for (int y = 0; y < h; y++) {
            int inRow = y * packedW;
            int outRow = y * origW;
            for (int x = 0; x < origW; x++) {
                int g = (packed[inRow + (x >> bits)] >>> 8) & 0xFF;
                int idx = (g >>> ((x & (perPixel - 1)) * shiftStep)) & mask;
                out[outRow + x] = idx < pLen ? palette[idx] : 0;
            }
        }
        return out;
    }

    // =========================================================================
    //  VP8 Lossy Keyframe Decoder (RFC 6386)
    // =========================================================================

    private static final class BoolDecoder {
        private final byte[] data;
        private int pos;
        private final int end;
        private int range = 255;
        private int value;
        private int count;

        BoolDecoder(byte[] data, int off, int end) throws IOException {
            this.data = data;
            this.pos = off;
            this.end = end;
            if (off + 2 > end) throw new IOException("Truncated VP8 bool stream");
            this.value = ((data[pos++] & 0xFF) << 8) | (data[pos++] & 0xFF);
            this.count = 0;
        }

        int readBool(int prob) {
            int split = 1 + (((range - 1) * prob) >> 8);
            int splitShifted = split << 8;
            int bit;
            if (value >= splitShifted) {
                bit = 1;
                range -= split;
                value -= splitShifted;
            } else {
                bit = 0;
                range = split;
            }
            while (range < 128) {
                range <<= 1;
                value <<= 1;
                if (++count == 8) {
                    count = 0;
                    if (pos < end) value |= (data[pos++] & 0xFF);
                }
            }
            return bit;
        }

        int readLiteral(int bits) {
            int v = 0;
            for (int i = 0; i < bits; i++) v = (v << 1) | readBool(128);
            return v;
        }

        int readSigned(int bits) {
            int v = readLiteral(bits);
            return readBool(128) != 0 ? -v : v;
        }

        int readTree(byte[] tree, int[] probs, int probOff) {
            int i = 0;
            while ((i = tree[i + readBool(probs[probOff + (i >> 1)])]) > 0) {}
            return -i;
        }

        int readTreeByte(byte[] tree, byte[] probs) {
            int i = 0;
            while ((i = tree[i + readBool(probs[i >> 1] & 0xFF)]) > 0) {}
            return -i;
        }
    }

    // Quantization lookup tables (RFC 6386 §14.1)
    private static final int[] DC_QLOOKUP = {
        4,5,6,7,8,9,10,10,11,12,13,14,15,16,17,17,18,19,20,20,21,21,22,22,23,23,24,25,25,26,27,28,
        29,30,31,32,33,34,35,36,37,37,38,39,40,41,42,43,44,45,46,46,47,48,49,50,51,52,53,54,55,56,57,58,
        59,60,61,62,63,64,65,66,67,68,69,70,71,72,73,74,75,76,76,77,78,79,80,81,82,83,84,85,86,87,88,89,
        91,93,95,96,98,100,101,102,104,106,108,110,112,114,116,118,122,124,126,128,130,132,134,136,138,140,143,145,148,151,154,157
    };
    private static final int[] AC_QLOOKUP = {
        4,5,6,7,8,9,10,11,12,13,14,15,16,17,18,19,20,21,22,23,24,25,26,27,28,29,30,31,32,33,34,35,
        36,37,38,39,40,41,42,43,44,45,46,47,48,49,50,51,52,53,54,55,56,57,58,60,62,64,66,68,70,72,74,76,
        78,80,82,84,86,88,90,92,94,96,98,100,102,104,106,108,110,112,114,116,119,122,125,128,131,134,137,140,143,146,149,152,
        155,158,161,164,167,170,173,177,181,185,189,193,197,201,205,209,213,217,221,225,229,234,239,245,249,254,259,264,269,274,279,284
    };
    private static final int[] ZIGZAG = { 0,1,4,8,5,2,3,6,9,12,13,10,7,11,14,15 };
    private static final int[] COEFF_BANDS = { 0,1,2,3,6,4,5,6,6,6,6,6,6,6,6,7 };

    // Trees (RFC 6386 §9)
    private static final byte[] KF_YMODE_TREE = { -4, 2, 4, 6, -0, -1, -2, -3 };
    private static final byte[] KF_YMODE_PROBS = { (byte)145, (byte)156, (byte)163, (byte)128 };
    private static final byte[] KF_UV_MODE_TREE = { -0, 2, -1, 4, -2, -3 };
    private static final byte[] KF_UV_MODE_PROBS = { (byte)142, (byte)114, (byte)183 };
    private static final byte[] BMODE_TREE = { -0, 2, -1, 4, -2, 6, 8, 12, -3, 10, -5, -6, -4, 14, -7, 16, -8, -9 };
    private static final byte[] SEG_TREE = { 2, 4, -0, -1, -2, -3 };
    private static final byte[] COEFF_TREE = {
        -11, 2, -0, 4, -1, 6, 8, 12, -2, 10, -3, -4, 14, 16, -5, -6, 18, 20, -7, -8, -9, -10
    };
    private static final int[][] CAT_PROBS = {
        {159}, {165,145}, {173,148,140}, {176,155,140,135},
        {180,157,141,134,130}, {254,254,243,230,196,177,153,140,133,130,129}
    };
    private static final int[] CAT_BASE = { 5, 7, 11, 19, 35, 67 };

    // Exact RFC 6386 §13.1 KF_BMODE_PROB + §13.4 DEFAULT_COEFF_PROBS + COEFF_UPDATE_PROBS.
    private static final int[] DEFAULT_COEFF_PROBS = new int[4 * 8 * 3 * 11];
    private static final int[] COEFF_UPDATE_PROBS = new int[4 * 8 * 3 * 11];
    private static final int[][][] EXACT_KF_BMODE = new int[10][10][9];

    static {
        initVp8Tables();
    }

    private static void initVp8Tables() {
        // RFC 6386 §13.1 exact default intra 4x4 mode probabilities (10x10x9 = 900 bytes)
        int[] bmode = {
            231,120,48,89,115,113,120,152,112,  152,179,64,126,170,118,46,70,95,    175,69,143,80,85,82,72,155,103,
            56,58,10,171,218,189,17,13,152,     144,71,10,38,171,213,144,34,26,     114,26,17,163,44,195,21,10,173,
            121,24,80,195,26,62,44,64,85,       170,46,55,19,136,160,33,206,71,     63,20,8,114,114,208,12,9,226,
            81,40,11,96,182,84,29,16,36,
            134,183,89,137,98,101,106,165,148,  72,187,100,130,157,111,32,75,80,    66,102,167,99,74,62,40,234,128,
            41,53,9,178,241,141,26,8,107,       104,79,12,27,217,255,87,17,7,       74,43,26,146,73,166,49,23,157,
            65,38,105,160,51,52,31,115,128,     87,68,71,44,114,51,15,186,23,       47,41,14,110,182,183,21,17,194,
            66,45,25,102,197,189,23,18,22,
            88,88,147,150,42,46,45,196,205,     43,97,183,117,85,38,35,179,61,      39,53,200,87,26,21,43,232,171,
            56,34,51,104,114,102,29,93,77,      107,54,32,26,51,1,81,43,31,         39,28,85,171,58,165,90,98,64,
            34,22,116,206,23,34,43,166,73,      68,25,106,22,64,171,36,225,114,     34,19,21,102,132,188,16,76,124,
            62,18,78,95,85,57,50,48,51,
            193,101,35,159,215,111,89,46,111,   60,148,31,172,219,228,21,18,111,    112,113,77,85,179,255,38,120,114,
            40,42,1,196,245,209,10,25,109,      100,80,8,43,154,1,51,26,71,         88,43,29,140,166,213,37,43,154,
            61,63,30,155,67,45,68,1,209,        142,78,78,16,255,128,34,197,171,    41,40,5,102,211,183,4,1,221,
            51,50,17,168,209,192,23,25,82,
            125,98,42,88,104,85,117,175,82,     95,84,53,89,128,100,113,101,45,     75,79,123,47,51,128,81,171,1,
            57,17,5,71,102,57,53,41,49,         115,21,2,10,102,255,166,23,6,       38,33,13,121,57,73,26,1,85,
            41,10,67,138,77,110,90,47,114,      101,29,16,10,85,128,101,196,26,     57,18,10,102,102,213,34,20,43,
            117,20,15,36,163,128,68,1,26,
            138,31,36,171,27,166,38,44,229,     67,87,58,169,82,115,26,59,179,      63,59,90,180,59,166,93,73,154,
            40,40,21,116,143,209,34,39,175,     57,46,22,24,128,1,54,17,37,         47,15,16,183,34,223,49,45,183,
            46,17,33,183,6,98,15,32,183,        65,32,73,115,28,128,23,128,205,     40,3,9,115,51,192,18,6,223,
            87,37,9,115,59,77,64,21,47,
            104,55,44,218,9,54,53,130,226,      64,90,70,205,40,41,23,26,57,        54,57,112,184,5,41,38,166,213,
            30,34,26,133,152,116,10,32,134,     75,32,12,51,192,255,160,43,51,      39,19,53,221,26,114,32,73,255,
            31,9,65,234,2,15,1,118,73,          88,31,35,67,102,85,55,186,85,       56,21,23,111,59,205,45,37,192,
            55,38,70,124,73,102,1,34,98,
            102,61,71,37,34,53,31,243,192,      69,60,71,38,73,119,28,222,37,       68,45,128,34,1,47,11,245,171,
            62,17,19,70,146,85,55,62,70,        75,15,9,9,64,255,184,119,16,        37,43,37,154,100,163,85,160,1,
            63,9,92,136,28,64,32,201,85,        86,6,28,5,64,255,25,248,1,          56,8,17,132,137,255,55,116,128,
            58,15,20,82,135,57,26,121,40,
            164,50,31,137,154,133,25,35,218,    51,103,44,131,131,123,31,6,158,     86,40,64,135,148,224,45,183,128,
            22,26,17,131,240,154,14,1,209,      83,12,13,54,192,255,68,47,28,       45,16,21,91,64,222,7,1,197,
            56,21,39,155,60,138,23,102,213,     85,26,85,85,128,128,32,146,171,     18,11,7,63,144,171,4,4,246,
            35,27,10,146,174,171,12,26,128,
            190,80,35,99,180,80,126,54,45,      85,126,47,87,176,51,41,20,32,       101,75,128,139,118,146,116,128,85,
            56,41,15,176,236,85,37,9,62,        146,36,19,30,171,255,97,27,20,      71,30,17,119,118,255,17,18,138,
            101,38,60,138,55,70,43,26,142,      138,45,61,62,219,1,81,188,64,       32,41,20,117,151,142,20,21,163,
            112,19,12,61,195,128,48,4,24
        };
        int p = 0;
        for (int a = 0; a < 10; a++)
            for (int l = 0; l < 10; l++)
                for (int k = 0; k < 9; k++) EXACT_KF_BMODE[a][l][k] = bmode[p++];

        // RFC 6386 §13.4 default coefficient probabilities (4x8x3x11 = 1056)
        int[] defCoeff = {
            128,128,128,128,128,128,128,128,128,128,128,  128,128,128,128,128,128,128,128,128,128,128,  128,128,128,128,128,128,128,128,128,128,128,
            253,136,254,255,228,219,128,128,128,128,128,  189,129,242,255,227,213,255,219,128,128,128,  106,126,227,252,214,209,255,255,128,128,128,
            1,98,248,255,236,226,255,255,128,128,128,     181,133,238,254,221,234,255,154,128,128,128,  78,134,202,247,198,180,255,219,128,128,128,
            1,185,249,255,243,255,128,128,128,128,128,    184,150,247,255,236,224,128,128,128,128,128,  77,110,216,255,236,230,128,128,128,128,128,
            1,101,251,255,241,255,128,128,128,128,128,    170,139,241,252,236,209,255,255,128,128,128,  37,116,196,243,228,255,255,255,128,128,128,
            1,204,254,255,245,255,128,128,128,128,128,    207,160,250,255,238,128,128,128,128,128,128,  102,103,231,255,211,171,128,128,128,128,128,
            1,152,252,255,240,255,128,128,128,128,128,    177,135,243,255,234,225,128,128,128,128,128,  80,129,211,255,194,224,128,128,128,128,128,
            1,1,255,128,128,128,128,128,128,128,128,      246,1,255,128,128,128,128,128,128,128,128,    255,128,128,128,128,128,128,128,128,128,128,

            198,35,237,223,193,187,162,160,145,155,62,    131,45,198,221,172,176,220,157,252,221,1,     68,47,146,208,149,167,221,162,255,223,128,
            1,149,241,255,221,224,255,255,128,128,128,    184,141,234,253,222,220,255,199,128,128,128,  81,99,181,242,176,190,249,202,255,255,128,
            1,129,232,253,214,197,242,196,255,255,128,    99,121,210,250,201,198,255,202,128,128,128,   23,91,163,242,170,187,247,210,255,255,128,
            1,200,246,255,234,255,128,128,128,128,128,    109,178,241,255,231,245,255,255,128,128,128,  44,130,201,253,205,192,255,255,128,128,128,
            1,132,239,251,219,209,255,165,128,128,128,    94,136,225,251,218,190,255,255,128,128,128,   22,100,174,245,186,161,255,199,128,128,128,
            1,182,249,255,232,235,128,128,128,128,128,    124,143,241,255,227,234,128,128,128,128,128,  35,77,181,251,193,211,255,205,128,128,128,
            1,157,247,255,236,231,255,255,128,128,128,    121,141,235,255,225,227,255,255,128,128,128,  45,99,188,251,195,217,255,224,128,128,128,
            1,1,251,255,213,255,128,128,128,128,128,      203,1,248,255,255,128,128,128,128,128,128,    137,1,177,255,224,255,128,128,128,128,128,

            253,9,248,251,207,208,255,192,128,128,128,    175,13,224,243,193,185,249,198,255,255,128,   73,17,171,221,161,179,236,167,255,234,128,
            1,95,247,253,212,183,255,255,128,128,128,     239,90,244,250,211,209,255,255,128,128,128,   155,77,195,248,188,195,255,255,128,128,128,
            1,24,239,251,218,219,255,205,128,128,128,     201,51,219,255,196,186,128,128,128,128,128,   69,46,190,239,201,218,255,228,128,128,128,
            1,191,251,255,255,128,128,128,128,128,128,    223,165,249,255,213,255,128,128,128,128,128,  141,124,248,255,255,128,128,128,128,128,128,
            1,16,248,255,255,128,128,128,128,128,128,     190,36,230,255,236,255,128,128,128,128,128,   149,1,255,128,128,128,128,128,128,128,128,
            1,226,255,128,128,128,128,128,128,128,128,    247,192,255,128,128,128,128,128,128,128,128,  240,128,255,128,128,128,128,128,128,128,128,
            1,134,252,255,255,128,128,128,128,128,128,    213,62,250,255,255,128,128,128,128,128,128,   55,93,255,128,128,128,128,128,128,128,128,
            128,128,128,128,128,128,128,128,128,128,128,  128,128,128,128,128,128,128,128,128,128,128,  128,128,128,128,128,128,128,128,128,128,128,

            202,24,213,235,186,191,220,160,240,175,255,   126,38,182,232,169,184,228,174,255,187,128,   61,46,138,219,151,178,240,170,255,216,128,
            1,112,230,250,199,191,247,159,255,255,128,    166,109,228,252,211,215,255,174,128,128,128,  39,77,162,232,172,180,245,178,255,255,128,
            1,52,220,246,198,199,249,220,255,255,128,     124,74,191,243,183,193,250,221,255,255,128,   24,71,130,219,154,170,243,182,255,255,128,
            1,182,225,249,219,240,255,224,128,128,128,    149,150,226,252,216,205,255,171,128,128,128,  28,108,170,242,183,194,254,223,255,255,128,
            1,81,230,252,204,203,255,192,128,128,128,     123,102,209,247,188,196,255,233,128,128,128,  20,95,153,243,164,173,255,203,128,128,128,
            1,222,248,255,216,213,128,128,128,128,128,    168,175,246,252,235,205,255,255,128,128,128,  47,116,215,255,211,212,255,255,128,128,128,
            1,121,236,253,212,214,255,255,128,128,128,    141,84,213,252,201,202,255,219,128,128,128,   42,80,160,240,162,185,255,205,128,128,128,
            1,1,255,128,128,128,128,128,128,128,128,      244,1,255,128,128,128,128,128,128,128,128,    238,1,255,128,128,128,128,128,128,128,128
        };
        System.arraycopy(defCoeff, 0, DEFAULT_COEFF_PROBS, 0, defCoeff.length);

        // RFC 6386 §13.4 coeff_update_probs (4x8x3x11 = 1056)
        int[] upd = {
            255,255,255,255,255,255,255,255,255,255,255,  255,255,255,255,255,255,255,255,255,255,255,  255,255,255,255,255,255,255,255,255,255,255,
            176,246,255,255,255,255,255,255,255,255,255,  223,241,252,255,255,255,255,255,255,255,255,  249,253,253,255,255,255,255,255,255,255,255,
            255,244,252,255,255,255,255,255,255,255,255,  234,254,254,255,255,255,255,255,255,255,255,  253,255,255,255,255,255,255,255,255,255,255,
            255,246,254,255,255,255,255,255,255,255,255,  239,253,254,255,255,255,255,255,255,255,255,  254,255,254,255,255,255,255,255,255,255,255,
            255,248,254,255,255,255,255,255,255,255,255,  251,255,254,255,255,255,255,255,255,255,255,  255,255,255,255,255,255,255,255,255,255,255,
            255,253,254,255,255,255,255,255,255,255,255,  251,254,254,255,255,255,255,255,255,255,255,  254,255,254,255,255,255,255,255,255,255,255,
            255,254,253,255,254,255,255,255,255,255,255,  250,255,254,255,254,255,255,255,255,255,255,  254,255,255,255,255,255,255,255,255,255,255,
            255,255,255,255,255,255,255,255,255,255,255,  255,255,255,255,255,255,255,255,255,255,255,  255,255,255,255,255,255,255,255,255,255,255,

            217,255,255,255,255,255,255,255,255,255,255,  225,252,241,253,255,255,254,255,255,255,255,  234,250,241,250,253,255,253,254,255,255,255,
            255,254,255,255,255,255,255,255,255,255,255,  223,254,254,255,255,255,255,255,255,255,255,  238,253,254,254,255,255,255,255,255,255,255,
            255,248,254,255,255,255,255,255,255,255,255,  249,254,255,255,255,255,255,255,255,255,255,  255,255,255,255,255,255,255,255,255,255,255,
            255,253,255,255,255,255,255,255,255,255,255,  247,254,255,255,255,255,255,255,255,255,255,  255,255,255,255,255,255,255,255,255,255,255,
            255,253,254,255,255,255,255,255,255,255,255,  252,255,255,255,255,255,255,255,255,255,255,  255,255,255,255,255,255,255,255,255,255,255,
            255,254,254,255,255,255,255,255,255,255,255,  253,255,255,255,255,255,255,255,255,255,255,  255,255,255,255,255,255,255,255,255,255,255,
            255,254,253,255,255,255,255,255,255,255,255,  250,255,255,255,255,255,255,255,255,255,255,  254,255,255,255,255,255,255,255,255,255,255,
            255,255,255,255,255,255,255,255,255,255,255,  255,255,255,255,255,255,255,255,255,255,255,  255,255,255,255,255,255,255,255,255,255,255,

            186,251,250,255,255,255,255,255,255,255,255,  234,251,244,254,255,255,255,255,255,255,255,  251,251,243,253,254,255,254,255,255,255,255,
            255,253,254,255,255,255,255,255,255,255,255,  236,253,254,255,255,255,255,255,255,255,255,  251,253,253,254,254,255,255,255,255,255,255,
            255,254,254,255,255,255,255,255,255,255,255,  254,254,254,255,255,255,255,255,255,255,255,  255,255,255,255,255,255,255,255,255,255,255,
            255,254,255,255,255,255,255,255,255,255,255,  254,254,255,255,255,255,255,255,255,255,255,  254,255,255,255,255,255,255,255,255,255,255,
            255,255,255,255,255,255,255,255,255,255,255,  254,255,255,255,255,255,255,255,255,255,255,  255,255,255,255,255,255,255,255,255,255,255,
            255,255,255,255,255,255,255,255,255,255,255,  255,255,255,255,255,255,255,255,255,255,255,  255,255,255,255,255,255,255,255,255,255,255,
            255,255,255,255,255,255,255,255,255,255,255,  255,255,255,255,255,255,255,255,255,255,255,  255,255,255,255,255,255,255,255,255,255,255,
            255,255,255,255,255,255,255,255,255,255,255,  255,255,255,255,255,255,255,255,255,255,255,  255,255,255,255,255,255,255,255,255,255,255,

            248,255,255,255,255,255,255,255,255,255,255,  250,254,252,254,255,255,255,255,255,255,255,  248,254,249,253,255,255,255,255,255,255,255,
            255,253,253,255,255,255,255,255,255,255,255,  246,253,253,255,255,255,255,255,255,255,255,  252,254,251,254,254,255,255,255,255,255,255,
            255,254,252,255,255,255,255,255,255,255,255,  248,254,253,255,255,255,255,255,255,255,255,  253,255,254,254,255,255,255,255,255,255,255,
            255,251,254,255,255,255,255,255,255,255,255,  245,251,254,255,255,255,255,255,255,255,255,  253,253,254,255,255,255,255,255,255,255,255,
            255,251,253,255,255,255,255,255,255,255,255,  252,253,254,255,255,255,255,255,255,255,255,  255,254,255,255,255,255,255,255,255,255,255,
            255,252,255,255,255,255,255,255,255,255,255,  249,255,254,255,255,255,255,255,255,255,255,  255,255,254,255,255,255,255,255,255,255,255,
            255,255,253,255,255,255,255,255,255,255,255,  250,255,255,255,255,255,255,255,255,255,255,  255,255,255,255,255,255,255,255,255,255,255,
            255,255,255,255,255,255,255,255,255,255,255,  254,255,255,255,255,255,255,255,255,255,255,  255,255,255,255,255,255,255,255,255,255,255
        };
        System.arraycopy(upd, 0, COEFF_UPDATE_PROBS, 0, upd.length);
    }

    private static BufferedImage decodeVp8Image(byte[] data, int off, int len, int maxDim) throws IOException {
        if (len < 10) throw new IOException("Truncated VP8 header");
        int tag = u24le(data, off);
        if ((tag & 1) != 0) throw new IOException("VP8 interframes unsupported");
        int part0Len = tag >>> 5;
        if ((data[off + 3] & 0xFF) != 0x9D || (data[off + 4] & 0xFF) != 0x01 || (data[off + 5] & 0xFF) != 0x2A) {
            throw new IOException("Invalid VP8 start code");
        }
        int w = ((data[off + 6] & 0xFF) | ((data[off + 7] & 0xFF) << 8)) & 0x3FFF;
        int h = ((data[off + 8] & 0xFF) | ((data[off + 9] & 0xFF) << 8)) & 0x3FFF;
        checkDims(w, h, maxDim);

        int part0Start = off + 10;
        int part0End = Math.min(off + len, part0Start + part0Len);
        BoolDecoder hdr = new BoolDecoder(data, part0Start, part0End);

        hdr.readLiteral(1); // color_space
        hdr.readLiteral(1); // clamping_type

        // Segmentation
        boolean segEnabled = hdr.readLiteral(1) != 0;
        boolean segUpdateMap = false;
        boolean segAbsDelta = false;
        int[] segQ = new int[4];
        int[] segLf = new int[4];
        byte[] segProbs = { (byte)255, (byte)255, (byte)255 };
        if (segEnabled) {
            segUpdateMap = hdr.readLiteral(1) != 0;
            boolean segUpdateData = hdr.readLiteral(1) != 0;
            if (segUpdateData) {
                segAbsDelta = hdr.readLiteral(1) != 0;
                for (int i = 0; i < 4; i++) if (hdr.readLiteral(1) != 0) segQ[i] = hdr.readSigned(7);
                for (int i = 0; i < 4; i++) if (hdr.readLiteral(1) != 0) segLf[i] = hdr.readSigned(6);
            }
            if (segUpdateMap) {
                for (int i = 0; i < 3; i++) segProbs[i] = (byte) (hdr.readLiteral(1) != 0 ? hdr.readLiteral(8) : 255);
            }
        }

        // Loop filter header
        int filterType = hdr.readLiteral(1);
        int filterLevel = hdr.readLiteral(6);
        int sharpnessLevel = hdr.readLiteral(3);
        if (hdr.readLiteral(1) != 0 && hdr.readLiteral(1) != 0) {
            for (int i = 0; i < 4; i++) if (hdr.readLiteral(1) != 0) hdr.readSigned(6);
            for (int i = 0; i < 4; i++) if (hdr.readLiteral(1) != 0) hdr.readSigned(6);
        }

        // Token partitions
        int numParts = 1 << hdr.readLiteral(2);
        BoolDecoder[] parts = new BoolDecoder[numParts];
        int pOff = part0End + (numParts - 1) * 3;
        for (int i = 0; i < numParts; i++) {
            int pLen = (i == numParts - 1) ? (off + len - pOff) : u24le(data, part0End + i * 3);
            if (pLen < 0 || pOff + pLen > off + len) throw new IOException("Truncated VP8 token partition");
            parts[i] = new BoolDecoder(data, pOff, pOff + pLen);
            pOff += pLen;
        }

        // Quantization
        int yAcQi = hdr.readLiteral(7);
        int yDcDelta = hdr.readLiteral(1) != 0 ? hdr.readSigned(4) : 0;
        int y2DcDelta = hdr.readLiteral(1) != 0 ? hdr.readSigned(4) : 0;
        int y2AcDelta = hdr.readLiteral(1) != 0 ? hdr.readSigned(4) : 0;
        int uvDcDelta = hdr.readLiteral(1) != 0 ? hdr.readSigned(4) : 0;
        int uvAcDelta = hdr.readLiteral(1) != 0 ? hdr.readSigned(4) : 0;

        int[][] qY1Dc = new int[4][1], qY1Ac = new int[4][1], qY2Dc = new int[4][1], qY2Ac = new int[4][1], qUvDc = new int[4][1], qUvAc = new int[4][1];
        for (int s = 0; s < 4; s++) {
            int base = segEnabled ? (segAbsDelta ? segQ[s] : yAcQi + segQ[s]) : yAcQi;
            qY1Dc[s][0] = DC_QLOOKUP[clamp127(base + yDcDelta)];
            qY1Ac[s][0] = AC_QLOOKUP[clamp127(base)];
            qY2Dc[s][0] = DC_QLOOKUP[clamp127(base + y2DcDelta)] * 2;
            qY2Ac[s][0] = Math.max(8, (AC_QLOOKUP[clamp127(base + y2AcDelta)] * 155) / 100);
            qUvDc[s][0] = Math.min(132, DC_QLOOKUP[clamp127(base + uvDcDelta)]);
            qUvAc[s][0] = AC_QLOOKUP[clamp127(base + uvAcDelta)];
        }

        hdr.readLiteral(1); // refresh_entropy_probs

        int[] coeffProbs = DEFAULT_COEFF_PROBS.clone();
        for (int i = 0; i < coeffProbs.length; i++) {
            if (hdr.readBool(COEFF_UPDATE_PROBS[i]) != 0) coeffProbs[i] = hdr.readLiteral(8);
        }

        boolean mbNoSkip = hdr.readLiteral(1) != 0;
        int probSkipFalse = mbNoSkip ? hdr.readLiteral(8) : 0;

        int mbCols = (w + 15) >> 4;
        int mbRows = (h + 15) >> 4;
        int yStride = mbCols * 16;
        int uvStride = mbCols * 8;
        int[] yPlane = new int[yStride * mbRows * 16];
        int[] uPlane = new int[uvStride * mbRows * 8];
        int[] vPlane = new int[uvStride * mbRows * 8];

        int[] aboveYMode = new int[mbCols * 4];
        int[] leftYMode = new int[4];
        int[] aboveY2Nz = new int[mbCols];
        int[] aboveYNz = new int[mbCols * 4];
        int[] aboveUNz = new int[mbCols * 2];
        int[] aboveVNz = new int[mbCols * 2];
        int[] leftYNz = new int[4];
        int[] leftUNz = new int[2];
        int[] leftVNz = new int[2];
        int[] coeffs = new int[16];
        int[] y2Dc = new int[16];
        int[] subModes = new int[16];
        int[] block16 = new int[256];
        int[] block8 = new int[64];
        int[] block4 = new int[16];
        int[] mbFilterLevel = new int[mbCols * mbRows];
        boolean[] mbHasSub = new boolean[mbCols * mbRows];
        boolean[] mbSkipArr = new boolean[mbCols * mbRows];

        for (int mbY = 0; mbY < mbRows; mbY++) {
            BoolDecoder tok = parts[mbY % numParts];
            Arrays.fill(leftYMode, 0);
            int leftY2Nz = 0;
            Arrays.fill(leftYNz, 0);
            Arrays.fill(leftUNz, 0);
            Arrays.fill(leftVNz, 0);

            for (int mbX = 0; mbX < mbCols; mbX++) {
                int seg = (segEnabled && segUpdateMap) ? hdr.readTreeByte(SEG_TREE, segProbs) : 0;
                boolean skip = mbNoSkip && hdr.readBool(probSkipFalse) != 0;
                int yMode = hdr.readTreeByte(KF_YMODE_TREE, KF_YMODE_PROBS);
                if (yMode == 4) { // B_PRED
                    for (int sy = 0; sy < 4; sy++) {
                        for (int sx = 0; sx < 4; sx++) {
                            int above = (sy == 0) ? aboveYMode[mbX * 4 + sx] : subModes[(sy - 1) * 4 + sx];
                            int left = (sx == 0) ? leftYMode[sy] : subModes[sy * 4 + sx - 1];
                            int bm = hdr.readTree(BMODE_TREE, EXACT_KF_BMODE[above][left], 0);
                            subModes[sy * 4 + sx] = bm;
                        }
                    }
                    for (int i = 0; i < 4; i++) {
                        aboveYMode[mbX * 4 + i] = subModes[12 + i];
                        leftYMode[i] = subModes[i * 4 + 3];
                    }
                } else {
                    int bEquiv = switch (yMode) {
                        case 0 -> 0; case 1 -> 2; case 2 -> 3; default -> 1;
                    };
                    for (int i = 0; i < 4; i++) {
                        aboveYMode[mbX * 4 + i] = bEquiv;
                        leftYMode[i] = bEquiv;
                    }
                }
                int uvMode = hdr.readTreeByte(KF_UV_MODE_TREE, KF_UV_MODE_PROBS);

                int mbIdx = mbY * mbCols + mbX;
                mbHasSub[mbIdx] = (yMode == 4);
                mbSkipArr[mbIdx] = skip;
                int lf = segEnabled ? (segAbsDelta ? segLf[seg] : filterLevel + segLf[seg]) : filterLevel;
                mbFilterLevel[mbIdx] = Math.max(0, Math.min(63, lf));

                // Decode tokens & reconstruct Y
                boolean hasY2 = (yMode != 4);
                if (skip) {
                    Arrays.fill(y2Dc, 0);
                    if (hasY2) { aboveY2Nz[mbX] = 0; leftY2Nz = 0; }
                    for (int i = 0; i < 4; i++) { aboveYNz[mbX * 4 + i] = 0; leftYNz[i] = 0; }
                    for (int i = 0; i < 2; i++) { aboveUNz[mbX * 2 + i] = 0; leftUNz[i] = 0; aboveVNz[mbX * 2 + i] = 0; leftVNz[i] = 0; }
                } else {
                    if (hasY2) {
                        Arrays.fill(coeffs, 0);
                        int nz = decodeTokens(tok, coeffProbs, 1, 0, aboveY2Nz[mbX] + leftY2Nz, qY2Dc[seg][0], qY2Ac[seg][0], coeffs);
                        aboveY2Nz[mbX] = nz;
                        leftY2Nz = nz;
                        iwht4x4(coeffs, y2Dc);
                    }
                }

                int px = mbX * 16, py = mbY * 16;
                if (yMode != 4) {
                    predict16x16(yMode, yPlane, yStride, px, py, block16);
                    for (int sy = 0; sy < 4; sy++) {
                        for (int sx = 0; sx < 4; sx++) {
                            int bIdx = sy * 4 + sx;
                            int resNz = 0;
                            Arrays.fill(coeffs, 0);
                            if (!skip) {
                                resNz = decodeTokens(tok, coeffProbs, 0, 1, aboveYNz[mbX * 4 + sx] + leftYNz[sy], qY1Dc[seg][0], qY1Ac[seg][0], coeffs);
                                aboveYNz[mbX * 4 + sx] = resNz;
                                leftYNz[sy] = resNz;
                            }
                            coeffs[0] = y2Dc[bIdx];
                            if (resNz != 0 || coeffs[0] != 0) idctAdd4x4(coeffs, block16, sy * 4 * 16 + sx * 4, 16);
                        }
                    }
                    for (int r = 0; r < 16; r++) System.arraycopy(block16, r * 16, yPlane, (py + r) * yStride + px, 16);
                } else {
                    for (int sy = 0; sy < 4; sy++) {
                        for (int sx = 0; sx < 4; sx++) {
                            int bx = px + sx * 4, by = py + sy * 4;
                            predict4x4(subModes[sy * 4 + sx], yPlane, yStride, bx, by, sx, mbX, mbCols, block4);
                            if (!skip) {
                                Arrays.fill(coeffs, 0);
                                int nz = decodeTokens(tok, coeffProbs, 3, 0, aboveYNz[mbX * 4 + sx] + leftYNz[sy], qY1Dc[seg][0], qY1Ac[seg][0], coeffs);
                                aboveYNz[mbX * 4 + sx] = nz;
                                leftYNz[sy] = nz;
                                if (nz != 0) idctAdd4x4(coeffs, block4, 0, 4);
                            }
                            for (int r = 0; r < 4; r++) System.arraycopy(block4, r * 4, yPlane, (by + r) * yStride + bx, 4);
                        }
                    }
                }

                // Reconstruct U and V
                reconstructChroma(uvMode, uPlane, uvStride, mbX, mbY, skip, tok, coeffProbs, aboveUNz, leftUNz, qUvDc[seg][0], qUvAc[seg][0], coeffs, block8);
                reconstructChroma(uvMode, vPlane, uvStride, mbX, mbY, skip, tok, coeffProbs, aboveVNz, leftVNz, qUvDc[seg][0], qUvAc[seg][0], coeffs, block8);
            }
        }

        if (filterLevel > 0) {
            applyLoopFilter(yPlane, uPlane, vPlane, yStride, uvStride, mbCols, mbRows, filterType, sharpnessLevel, mbFilterLevel, mbHasSub, mbSkipArr);
        }

        // Convert YUV420 to ARGB using bilinear (9:3:3:1) chroma upsampling matching libwebp.
        int uvW = (w + 1) >> 1;
        int uvH = (h + 1) >> 1;
        int[] argb = new int[w * h];
        for (int y = 0; y < h; y++) {
            int yRow = y * yStride;
            int cy0 = y >> 1;
            int cy1 = (y & 1) == 0 ? Math.max(0, cy0 - 1) : Math.min(uvH - 1, cy0 + 1);
            int r0 = cy0 * uvStride, r1 = cy1 * uvStride;
            int outRow = y * w;
            for (int x = 0; x < w; x++) {
                int cx0 = x >> 1;
                int cx1 = (x & 1) == 0 ? Math.max(0, cx0 - 1) : Math.min(uvW - 1, cx0 + 1);
                int Y = yPlane[yRow + x];
                int U = ((9 * uPlane[r0 + cx0] + 3 * uPlane[r0 + cx1] + 3 * uPlane[r1 + cx0] + uPlane[r1 + cx1] + 8) >> 4) - 128;
                int V = ((9 * vPlane[r0 + cx0] + 3 * vPlane[r0 + cx1] + 3 * vPlane[r1 + cx0] + vPlane[r1 + cx1] + 8) >> 4) - 128;
                int c = Y - 16;
                int r = clamp255((298 * c + 409 * V + 128) >> 8);
                int g = clamp255((298 * c - 100 * U - 208 * V + 128) >> 8);
                int b = clamp255((298 * c + 516 * U + 128) >> 8);
                argb[outRow + x] = 0xFF000000 | (r << 16) | (g << 8) | b;
            }
        }
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        img.setRGB(0, 0, w, h, argb, 0, w);
        return img;
    }

    private static void reconstructChroma(int uvMode, int[] plane, int stride, int mbX, int mbY, boolean skip,
                                          BoolDecoder tok, int[] coeffProbs, int[] aboveNz, int[] leftNz,
                                          int qDc, int qAc, int[] coeffs, int[] block8) {
        int ux = mbX * 8, uy = mbY * 8;
        predict8x8(uvMode, plane, stride, ux, uy, block8);
        if (!skip) {
            for (int sy = 0; sy < 2; sy++) {
                for (int sx = 0; sx < 2; sx++) {
                    Arrays.fill(coeffs, 0);
                    int nz = decodeTokens(tok, coeffProbs, 2, 0, aboveNz[mbX * 2 + sx] + leftNz[sy], qDc, qAc, coeffs);
                    aboveNz[mbX * 2 + sx] = nz;
                    leftNz[sy] = nz;
                    if (nz != 0) idctAdd4x4(coeffs, block8, sy * 4 * 8 + sx * 4, 8);
                }
            }
        }
        for (int r = 0; r < 8; r++) System.arraycopy(block8, r * 8, plane, (uy + r) * stride + ux, 8);
    }

    private static int decodeTokens(BoolDecoder bd, int[] probs, int planeType, int startPos, int ctx,
                                    int qDc, int qAc, int[] out) {
        int pos = startPos;
        boolean skipEob = false;
        int hasNz = 0;
        while (pos < 16) {
            int pOff = ((planeType * 8 + COEFF_BANDS[pos]) * 3 + ctx) * 11;
            if (!skipEob && bd.readBool(probs[pOff]) == 0) break; // EOB
            if (bd.readBool(probs[pOff + 1]) == 0) {
                ctx = 0;
                skipEob = true;
                pos++;
                continue;
            }
            skipEob = false;
            int v;
            if (bd.readBool(probs[pOff + 2]) == 0) {
                v = 1;
                ctx = 1;
            } else {
                ctx = 2;
                if (bd.readBool(probs[pOff + 3]) == 0) {
                    if (bd.readBool(probs[pOff + 4]) == 0) v = 2;
                    else v = 3 + bd.readBool(probs[pOff + 5]);
                } else {
                    int cat;
                    if (bd.readBool(probs[pOff + 6]) == 0) {
                        cat = bd.readBool(probs[pOff + 7]) == 0 ? 0 : 1;
                    } else if (bd.readBool(probs[pOff + 8]) == 0) {
                        cat = bd.readBool(probs[pOff + 9]) == 0 ? 2 : 3;
                    } else {
                        cat = bd.readBool(probs[pOff + 10]) == 0 ? 4 : 5;
                    }
                    v = CAT_BASE[cat];
                    int[] cp = CAT_PROBS[cat];
                    int extra = 0;
                    for (int p : cp) extra = (extra << 1) | bd.readBool(p);
                    v += extra;
                }
            }
            if (bd.readBool(128) != 0) v = -v;
            out[ZIGZAG[pos]] = v * (pos == 0 ? qDc : qAc);
            hasNz = 1;
            pos++;
        }
        return hasNz;
    }

    private static void iwht4x4(int[] in, int[] out) {
        int[] tmp = new int[16];
        for (int i = 0; i < 4; i++) {
            int a1 = in[i] + in[12 + i], b1 = in[4 + i] + in[8 + i];
            int c1 = in[4 + i] - in[8 + i], d1 = in[i] - in[12 + i];
            tmp[i] = a1 + b1; tmp[4 + i] = c1 + d1; tmp[8 + i] = a1 - b1; tmp[12 + i] = d1 - c1;
        }
        for (int i = 0; i < 4; i++) {
            int o = i * 4;
            int a1 = tmp[o] + tmp[o + 3], b1 = tmp[o + 1] + tmp[o + 2];
            int c1 = tmp[o + 1] - tmp[o + 2], d1 = tmp[o] - tmp[o + 3];
            out[o] = (a1 + b1 + 3) >> 3;
            out[o + 1] = (c1 + d1 + 3) >> 3;
            out[o + 2] = (a1 - b1 + 3) >> 3;
            out[o + 3] = (d1 - c1 + 3) >> 3;
        }
    }

    private static void idctAdd4x4(int[] in, int[] dst, int off, int stride) {
        final int C1 = 20091, C2 = 35468;
        int[] tmp = new int[16];
        for (int i = 0; i < 4; i++) {
            int i0 = in[i], i1 = in[4 + i], i2 = in[8 + i], i3 = in[12 + i];
            int a1 = i0 + i2, b1 = i0 - i2;
            int t1 = (i1 * C2) >> 16;
            int t2 = i3 + ((i3 * C1) >> 16);
            int c1 = t1 - t2;
            t1 = i1 + ((i1 * C1) >> 16);
            t2 = (i3 * C2) >> 16;
            int d1 = t1 + t2;
            tmp[i] = a1 + d1; tmp[12 + i] = a1 - d1; tmp[4 + i] = b1 + c1; tmp[8 + i] = b1 - c1;
        }
        for (int i = 0; i < 4; i++) {
            int r = i * 4;
            int t0 = tmp[r], t1 = tmp[r + 1], t2 = tmp[r + 2], t3 = tmp[r + 3];
            int a1 = t0 + t2, b1 = t0 - t2;
            int u1 = (t1 * C2) >> 16, u2 = t3 + ((t3 * C1) >> 16);
            int c1 = u1 - u2;
            u1 = t1 + ((t1 * C1) >> 16); u2 = (t3 * C2) >> 16;
            int d1 = u1 + u2;
            int row = off + i * stride;
            dst[row]     = clamp255(dst[row]     + ((a1 + d1 + 4) >> 3));
            dst[row + 1] = clamp255(dst[row + 1] + ((b1 + c1 + 4) >> 3));
            dst[row + 2] = clamp255(dst[row + 2] + ((b1 - c1 + 4) >> 3));
            dst[row + 3] = clamp255(dst[row + 3] + ((a1 - d1 + 4) >> 3));
        }
    }

    private static void predict16x16(int mode, int[] plane, int stride, int px, int py, int[] dst) {
        predictNxN(mode, 16, 4, plane, stride, px, py, dst);
    }

    private static void predict8x8(int mode, int[] plane, int stride, int px, int py, int[] dst) {
        predictNxN(mode, 8, 3, plane, stride, px, py, dst);
    }

    private static void predictNxN(int mode, int n, int shift, int[] plane, int stride, int px, int py, int[] dst) {
        if (mode == 0) { // DC
            int sum = 0, cnt = 0;
            if (py > 0) { for (int i = 0; i < n; i++) sum += plane[(py - 1) * stride + px + i]; cnt++; }
            if (px > 0) { for (int i = 0; i < n; i++) sum += plane[(py + i) * stride + px - 1]; cnt++; }
            int dc = cnt == 0 ? 128 : (cnt == 1 ? (sum + (n >> 1)) >> shift : (sum + n) >> (shift + 1));
            Arrays.fill(dst, 0, n * n, dc);
        } else if (mode == 1) { // V
            for (int x = 0; x < n; x++) {
                int v = py > 0 ? plane[(py - 1) * stride + px + x] : 127;
                for (int y = 0; y < n; y++) dst[y * n + x] = v;
            }
        } else if (mode == 2) { // H
            for (int y = 0; y < n; y++) {
                int h = px > 0 ? plane[(py + y) * stride + px - 1] : 129;
                Arrays.fill(dst, y * n, (y + 1) * n, h);
            }
        } else { // TM
            int tl = (px > 0 && py > 0) ? plane[(py - 1) * stride + px - 1] : (py == 0 ? 127 : 129);
            for (int y = 0; y < n; y++) {
                int l = px > 0 ? plane[(py + y) * stride + px - 1] : 129;
                for (int x = 0; x < n; x++) {
                    int t = py > 0 ? plane[(py - 1) * stride + px + x] : 127;
                    dst[y * n + x] = clamp255(l + t - tl);
                }
            }
        }
    }

    private static int avg3(int a, int b, int c) { return (a + 2 * b + c + 2) >> 2; }
    private static int avg2i(int a, int b) { return (a + b + 1) >> 1; }

    private static void predict4x4(int mode, int[] yPlane, int stride, int bx, int by, int sx, int mbX, int mbCols, int[] dst) {
        int[] a = new int[8];
        int[] l = new int[4];
        int p = (bx > 0 && by > 0) ? yPlane[(by - 1) * stride + bx - 1] : (by == 0 ? 127 : 129);
        for (int i = 0; i < 4; i++) {
            a[i] = by > 0 ? yPlane[(by - 1) * stride + bx + i] : 127;
            l[i] = bx > 0 ? yPlane[(by + i) * stride + bx - 1] : 129;
        }
        int mbTopY = by & ~15;
        if (by == 0) {
            a[4] = a[5] = a[6] = a[7] = 127;
        } else if (sx < 3) {
            for (int i = 0; i < 4; i++) a[4 + i] = yPlane[(by - 1) * stride + bx + 4 + i];
        } else if (mbTopY == 0) {
            a[4] = a[5] = a[6] = a[7] = 127;
        } else if (bx + 4 < mbCols * 16) {
            for (int i = 0; i < 4; i++) a[4 + i] = yPlane[(mbTopY - 1) * stride + bx + 4 + i];
        } else {
            int edge = yPlane[(mbTopY - 1) * stride + bx + 3];
            a[4] = a[5] = a[6] = a[7] = edge;
        }
        switch (mode) {
            case 0 -> { // B_DC
                int dc = (a[0]+a[1]+a[2]+a[3]+l[0]+l[1]+l[2]+l[3]+4) >> 3;
                Arrays.fill(dst, dc);
            }
            case 1 -> { // B_TM
                for (int y = 0; y < 4; y++) for (int x = 0; x < 4; x++) dst[y * 4 + x] = clamp255(l[y] + a[x] - p);
            }
            case 2 -> { // B_VE
                int v0 = avg3(p, a[0], a[1]), v1 = avg3(a[0], a[1], a[2]), v2 = avg3(a[1], a[2], a[3]), v3 = avg3(a[2], a[3], a[4]);
                for (int y = 0; y < 4; y++) { dst[y*4]=v0; dst[y*4+1]=v1; dst[y*4+2]=v2; dst[y*4+3]=v3; }
            }
            case 3 -> { // B_HE
                int h0 = avg3(p, l[0], l[1]), h1 = avg3(l[0], l[1], l[2]), h2 = avg3(l[1], l[2], l[3]), h3 = avg3(l[2], l[3], l[3]);
                Arrays.fill(dst, 0, 4, h0); Arrays.fill(dst, 4, 8, h1); Arrays.fill(dst, 8, 12, h2); Arrays.fill(dst, 12, 16, h3);
            }
            case 4 -> { // B_LD
                dst[0]=avg3(a[0],a[1],a[2]);
                dst[1]=dst[4]=avg3(a[1],a[2],a[3]);
                dst[2]=dst[5]=dst[8]=avg3(a[2],a[3],a[4]);
                dst[3]=dst[6]=dst[9]=dst[12]=avg3(a[3],a[4],a[5]);
                dst[7]=dst[10]=dst[13]=avg3(a[4],a[5],a[6]);
                dst[11]=dst[14]=avg3(a[5],a[6],a[7]);
                dst[15]=avg3(a[6],a[7],a[7]);
            }
            case 5 -> { // B_RD
                dst[12]=avg3(l[3],l[2],l[1]);
                dst[8]=dst[13]=avg3(l[2],l[1],l[0]);
                dst[4]=dst[9]=dst[14]=avg3(l[1],l[0],p);
                dst[0]=dst[5]=dst[10]=dst[15]=avg3(l[0],p,a[0]);
                dst[1]=dst[6]=dst[11]=avg3(p,a[0],a[1]);
                dst[2]=dst[7]=avg3(a[0],a[1],a[2]);
                dst[3]=avg3(a[1],a[2],a[3]);
            }
            case 6 -> { // B_VR
                dst[0]=dst[9]=avg2i(p,a[0]); dst[1]=dst[10]=avg2i(a[0],a[1]); dst[2]=dst[11]=avg2i(a[1],a[2]); dst[3]=avg2i(a[2],a[3]);
                dst[4]=dst[13]=avg3(l[0],p,a[0]); dst[5]=dst[14]=avg3(p,a[0],a[1]); dst[6]=dst[15]=avg3(a[0],a[1],a[2]); dst[7]=avg3(a[1],a[2],a[3]);
                dst[8]=avg3(l[1],l[0],p); dst[12]=avg3(l[2],l[1],l[0]);
            }
            case 7 -> { // B_VL
                dst[0]=avg2i(a[0],a[1]); dst[1]=dst[8]=avg2i(a[1],a[2]); dst[2]=dst[9]=avg2i(a[2],a[3]); dst[3]=dst[10]=avg2i(a[3],a[4]);
                dst[4]=avg3(a[0],a[1],a[2]); dst[5]=dst[12]=avg3(a[1],a[2],a[3]); dst[6]=dst[13]=avg3(a[2],a[3],a[4]); dst[7]=dst[14]=avg3(a[3],a[4],a[5]);
                dst[11]=avg2i(a[4],a[5]); dst[15]=avg3(a[4],a[5],a[6]);
            }
            case 8 -> { // B_HD
                dst[0]=dst[6]=avg2i(l[0],p); dst[1]=dst[7]=avg3(l[0],p,a[0]); dst[2]=avg3(p,a[0],a[1]); dst[3]=avg3(a[0],a[1],a[2]);
                dst[4]=dst[10]=avg2i(l[1],l[0]); dst[5]=dst[11]=avg3(l[1],l[0],p);
                dst[8]=dst[14]=avg2i(l[2],l[1]); dst[9]=dst[15]=avg3(l[2],l[1],l[0]);
                dst[12]=avg2i(l[3],l[2]); dst[13]=avg3(l[3],l[2],l[1]);
            }
            default -> { // B_HU (9)
                dst[0]=avg2i(l[0],l[1]); dst[1]=avg3(l[0],l[1],l[2]); dst[2]=dst[4]=avg2i(l[1],l[2]); dst[3]=dst[5]=avg3(l[1],l[2],l[3]);
                dst[6]=dst[8]=avg2i(l[2],l[3]); dst[7]=dst[9]=avg3(l[2],l[3],l[3]);
                dst[10]=dst[11]=dst[12]=dst[13]=dst[14]=dst[15]=l[3];
            }
        }
    }

    // Standard RFC 6386 §15 loop filter (normal & simple)
    private static void applyLoopFilter(int[] yP, int[] uP, int[] vP, int yS, int uvS, int mbCols, int mbRows,
                                        int filterType, int sharpness, int[] mbLf, boolean[] mbHasSub, boolean[] mbSkip) {
        for (int mbY = 0; mbY < mbRows; mbY++) {
            for (int mbX = 0; mbX < mbCols; mbX++) {
                int idx = mbY * mbCols + mbX;
                int level = mbLf[idx];
                if (level == 0) continue;
                int interior = sharpness > 0 ? Math.min(level >> (sharpness > 4 ? 2 : 1), 9 - sharpness) : level;
                if (interior < 1) interior = 1;
                int mbedge = (level + 2) * 2 + interior;
                int bedge = level * 2 + interior;
                int hev = level >= 40 ? 2 : (level >= 15 ? 1 : 0);
                boolean filterInner = mbHasSub[idx] || !mbSkip[idx];

                if (filterType == 1) { // Simple
                    if (mbX > 0) simpleFilterEdge(yP, mbY * 16 * yS + mbX * 16, yS, 1, 16, mbedge);
                    if (filterInner) {
                        for (int k = 4; k < 16; k += 4) simpleFilterEdge(yP, mbY * 16 * yS + mbX * 16 + k, yS, 1, 16, bedge);
                    }
                    if (mbY > 0) simpleFilterEdge(yP, mbY * 16 * yS + mbX * 16, 1, yS, 16, mbedge);
                    if (filterInner) {
                        for (int k = 4; k < 16; k += 4) simpleFilterEdge(yP, (mbY * 16 + k) * yS + mbX * 16, 1, yS, 16, bedge);
                    }
                } else { // Normal
                    if (mbX > 0) {
                        normalMbEdge(yP, mbY * 16 * yS + mbX * 16, yS, 1, 16, mbedge, interior, hev);
                        normalMbEdge(uP, mbY * 8 * uvS + mbX * 8, uvS, 1, 8, mbedge, interior, hev);
                        normalMbEdge(vP, mbY * 8 * uvS + mbX * 8, uvS, 1, 8, mbedge, interior, hev);
                    }
                    if (filterInner) {
                        for (int k = 4; k < 16; k += 4) normalSubEdge(yP, mbY * 16 * yS + mbX * 16 + k, yS, 1, 16, bedge, interior, hev);
                        normalSubEdge(uP, mbY * 8 * uvS + mbX * 8 + 4, uvS, 1, 8, bedge, interior, hev);
                        normalSubEdge(vP, mbY * 8 * uvS + mbX * 8 + 4, uvS, 1, 8, bedge, interior, hev);
                    }
                    if (mbY > 0) {
                        normalMbEdge(yP, mbY * 16 * yS + mbX * 16, 1, yS, 16, mbedge, interior, hev);
                        normalMbEdge(uP, mbY * 8 * uvS + mbX * 8, 1, uvS, 8, mbedge, interior, hev);
                        normalMbEdge(vP, mbY * 8 * uvS + mbX * 8, 1, uvS, 8, mbedge, interior, hev);
                    }
                    if (filterInner) {
                        for (int k = 4; k < 16; k += 4) normalSubEdge(yP, (mbY * 16 + k) * yS + mbX * 16, 1, yS, 16, bedge, interior, hev);
                        normalSubEdge(uP, (mbY * 8 + 4) * uvS + mbX * 8, 1, uvS, 8, bedge, interior, hev);
                        normalSubEdge(vP, (mbY * 8 + 4) * uvS + mbX * 8, 1, uvS, 8, bedge, interior, hev);
                    }
                }
            }
        }
    }

    private static int clampSigned(int v) { return Math.max(-128, Math.min(127, v)); }

    private static void simpleFilterEdge(int[] p, int base, int rowStep, int pixStep, int n, int limit) {
        for (int i = 0; i < n; i++) {
            int o = base + i * rowStep;
            int p1 = p[o - 2 * pixStep], p0 = p[o - pixStep], q0 = p[o], q1 = p[o + pixStep];
            if (Math.abs(p0 - q0) * 2 + (Math.abs(p1 - q1) >> 1) <= limit) {
                int w = clampSigned(clampSigned(p1 - q1) + 3 * (q0 - p0));
                int a1 = clampSigned(w + 4) >> 3;
                int a2 = clampSigned(w + 3) >> 3;
                p[o - pixStep] = clamp255(p0 + a2);
                p[o] = clamp255(q0 - a1);
            }
        }
    }

    private static void normalMbEdge(int[] p, int base, int rowStep, int pixStep, int n, int bLim, int iLim, int hev) {
        for (int i = 0; i < n; i++) {
            int o = base + i * rowStep;
            int p3 = p[o - 4 * pixStep], p2 = p[o - 3 * pixStep], p1 = p[o - 2 * pixStep], p0 = p[o - pixStep];
            int q0 = p[o], q1 = p[o + pixStep], q2 = p[o + 2 * pixStep], q3 = p[o + 3 * pixStep];
            if (Math.abs(p0 - q0) * 2 + (Math.abs(p1 - q1) >> 1) > bLim) continue;
            if (Math.abs(p3 - p2) > iLim || Math.abs(p2 - p1) > iLim || Math.abs(p1 - p0) > iLim
                    || Math.abs(q1 - q0) > iLim || Math.abs(q2 - q1) > iLim || Math.abs(q3 - q2) > iLim) continue;
            if (Math.abs(p1 - p0) > hev || Math.abs(q1 - q0) > hev) {
                int w = clampSigned(clampSigned(p1 - q1) + 3 * (q0 - p0));
                p[o - pixStep] = clamp255(p0 + (clampSigned(w + 3) >> 3));
                p[o] = clamp255(q0 - (clampSigned(w + 4) >> 3));
            } else {
                int w = clampSigned(clampSigned(p1 - q1) + 3 * (q0 - p0));
                int a = (27 * w + 63) >> 7;
                p[o - pixStep] = clamp255(p0 + a); p[o] = clamp255(q0 - a);
                a = (18 * w + 63) >> 7;
                p[o - 2 * pixStep] = clamp255(p1 + a); p[o + pixStep] = clamp255(q1 - a);
                a = (9 * w + 63) >> 7;
                p[o - 3 * pixStep] = clamp255(p2 + a); p[o + 2 * pixStep] = clamp255(q2 - a);
            }
        }
    }

    private static void normalSubEdge(int[] p, int base, int rowStep, int pixStep, int n, int bLim, int iLim, int hev) {
        for (int i = 0; i < n; i++) {
            int o = base + i * rowStep;
            int p3 = p[o - 4 * pixStep], p2 = p[o - 3 * pixStep], p1 = p[o - 2 * pixStep], p0 = p[o - pixStep];
            int q0 = p[o], q1 = p[o + pixStep], q2 = p[o + 2 * pixStep], q3 = p[o + 3 * pixStep];
            if (Math.abs(p0 - q0) * 2 + (Math.abs(p1 - q1) >> 1) > bLim) continue;
            if (Math.abs(p3 - p2) > iLim || Math.abs(p2 - p1) > iLim || Math.abs(p1 - p0) > iLim
                    || Math.abs(q1 - q0) > iLim || Math.abs(q2 - q1) > iLim || Math.abs(q3 - q2) > iLim) continue;
            boolean high = Math.abs(p1 - p0) > hev || Math.abs(q1 - q0) > hev;
            int w = clampSigned((high ? clampSigned(p1 - q1) : 0) + 3 * (q0 - p0));
            int a1 = clampSigned(w + 4) >> 3;
            int a2 = clampSigned(w + 3) >> 3;
            p[o - pixStep] = clamp255(p0 + a2);
            p[o] = clamp255(q0 - a1);
            if (!high) {
                int a = (a1 + 1) >> 1;
                p[o - 2 * pixStep] = clamp255(p1 + a);
                p[o + pixStep] = clamp255(q1 - a);
            }
        }
    }

    private static int clamp255(int v) { return v < 0 ? 0 : Math.min(255, v); }
    private static int clamp127(int v) { return v < 0 ? 0 : Math.min(127, v); }
}
