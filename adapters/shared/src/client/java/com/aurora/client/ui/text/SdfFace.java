package com.aurora.client.ui.text;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.resources.Identifier;

import java.io.IOException;
import java.nio.ByteBuffer;

final class SdfFace implements AutoCloseable {
    @FunctionalInterface
    interface FontBytesLoader {
        ByteBuffer load(Identifier resolvedFile) throws IOException;
    }

    private final FontBytesLoader bytesLoader;
    private final Identifier file;
    private final int weight;
    private final SdfAtlas atlas;
    private final Int2ObjectOpenHashMap<SdfAtlas.Cell> cells = new Int2ObjectOpenHashMap<>();
    private SdfStrike strike;

    SdfFace(FontBytesLoader bytesLoader, Identifier file, SdfAtlas atlas) {
        this.bytesLoader = bytesLoader;
        this.weight = com.aurora.client.ui.util.VariableFontAxis.weightFor(file);
        this.file = com.aurora.client.ui.util.VariableFontAxis.resolveResource(file.withPrefix("font/"));
        this.atlas = atlas;
    }

    boolean cached(int codePoint) { return cells.containsKey(codePoint); }

    SdfStrike.Bitmap render(int codePoint) throws IOException {
        if (strike == null) {
            strike = SdfStrike.openShared(bytesLoader.load(file), weight);
        }
        return strike.render(codePoint);
    }

    SdfAtlas.Cell cell(int codePoint) throws IOException {
        if (cells.containsKey(codePoint)) return cells.get(codePoint);
        SdfStrike.Bitmap bitmap = render(codePoint);
        SdfAtlas.Cell cell = bitmap == null ? null : atlas.add(bitmap);
        cells.put(codePoint, cell);
        return cell;
    }

    @Override public void close() {
        if (strike != null) strike.close();
    }
}
