package com.aurora.client.modrinth;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

/** Launcher-style bounded normalization, with built-in WebP support for Modrinth's thumbnails. */
public final class PackIconDecoder {
    public static final int MAX_BYTES = 512 * 1024;
    private static final int MAX_DIM = 1024;
    private PackIconDecoder() {}

    public static byte[] png(byte[] bytes) throws IOException {
        if (bytes == null || bytes.length == 0 || bytes.length > MAX_BYTES)
            throw new IOException("Invalid icon size");
        BufferedImage image;
        if (WebPDecoder.isWebP(bytes)) {
            image = WebPDecoder.decode(bytes, MAX_DIM);
        } else {
            try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
                var readers = ImageIO.getImageReaders(input);
                if (!readers.hasNext()) throw new IOException("Unsupported icon format");
                ImageReader reader = readers.next();
                try {
                    reader.setInput(input, true, true);
                    int width = reader.getWidth(0), height = reader.getHeight(0);
                    if (width < 1 || height < 1 || width > MAX_DIM || height > MAX_DIM)
                        throw new IOException("Icon dimensions exceed limit");
                    image = reader.read(0);
                } finally { reader.dispose(); }
            }
        }
        try {
            var output = new ByteArrayOutputStream();
            if (!ImageIO.write(image, "PNG", output)) throw new IOException("PNG writer unavailable");
            return output.toByteArray();
        } finally { image.flush(); }
    }
}
