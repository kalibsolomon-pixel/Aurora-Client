package com.aurora.client.ui.util;

import net.minecraft.client.renderer.texture.DynamicTexture;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.InvokeInstruction;

import static org.junit.jupiter.api.Assertions.*;

/** Check the selected Minecraft adapter without creating a graphics device. */
class DynamicTextureUploadTest {
    @Test void imageConstructorUploadsPixelsOnce() throws IOException {
        try (var stream = DynamicTexture.class.getResourceAsStream("DynamicTexture.class")) {
            assertNotNull(stream);
            var constructor = ClassFile.of().parse(stream.readAllBytes()).methods().stream()
                    .filter(method -> method.methodName().equalsString("<init>")
                            && method.methodType().equalsString(
                                    "(Ljava/util/function/Supplier;Lcom/mojang/blaze3d/platform/NativeImage;)V"))
                    .findFirst().orElseThrow();
            long uploads = constructor.code().orElseThrow().elementStream()
                    .filter(element -> element instanceof InvokeInstruction call
                            && call.name().equalsString("upload") && call.type().equalsString("()V"))
                    .count();
            assertEquals(1, uploads, "Check first uploads in map tiles, icons, rim masks, UI layers and canvases");
        }
    }
}
