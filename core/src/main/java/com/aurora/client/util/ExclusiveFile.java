package com.aurora.client.util;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Publish a completed sibling file without replacing an existing target. The caller owns the temporary file. */
public final class ExclusiveFile {
    private ExclusiveFile() {}

    public static void publish(Path temp, Path target) throws IOException {
        try {
            // Publish the completed file in one step, with exclusive creation even across processes.
            Files.createLink(target, temp);
        } catch (FileAlreadyExistsException occupied) {
            throw occupied;
        } catch (UnsupportedOperationException | IOException linkUnavailable) {
            // Filesystems without hard links still need an exclusive claim on the output name.
            // Creating the stream outside the copy's try block keeps existing files safe on collision.
            var output = Files.newOutputStream(target, java.nio.file.StandardOpenOption.CREATE_NEW,
                    java.nio.file.StandardOpenOption.WRITE);
            try (output) {
                Files.copy(temp, output);
            } catch (IOException | RuntimeException failure) {
                try { Files.deleteIfExists(target); } catch (IOException cleanup) { failure.addSuppressed(cleanup); }
                throw failure;
            }
        }
    }
}
