package com.aurora.client.mixin;

import com.aurora.client.AuroraClient;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.resourcepack.PackFolderTree;
import net.minecraft.network.chat.Component;
import net.minecraft.server.packs.FilePackResources;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackSelectionConfig;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.PathPackResources;
import net.minecraft.server.packs.linkfs.LinkFileSystem;
import net.minecraft.server.packs.repository.FolderRepositorySource;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackDetector;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.world.level.validation.DirectoryValidator;
import net.minecraft.world.level.validation.ForbiddenSymlinkInfo;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * Discovers client resource packs nested inside organizing subfolders under
 * {@code resourcepacks/} (e.g. {@code resourcepacks/PvP/16x/my_pack.zip}).
 *
 * <p>Top-level packs keep their exact vanilla IDs ({@code file/<name>}); nested
 * packs receive unique path-qualified IDs ({@code file/<folder>/<name>}) while
 * displaying their clean filename as title. Datapacks ({@link PackType#SERVER_DATA})
 * are never touched.
 */
@Mixin(FolderRepositorySource.class)
public abstract class FolderRepositorySourceMixin {

    @Shadow @Final private Path folder;
    @Shadow @Final private PackType packType;
    @Shadow @Final private PackSource packSource;
    @Shadow @Final private DirectoryValidator validator;
    @Shadow @Final private static PackSelectionConfig DISCOVERED_PACK_SELECTION_CONFIG;

    @Inject(method = "loadPacks", at = @At("TAIL"))
    private void aurora$loadNestedResourcePacks(Consumer<Pack> consumer, CallbackInfo ci) {
        if (this.packType != PackType.CLIENT_RESOURCES) return;
        if (!AuroraConfig.get().resourcepackFoldersEnabled) return;

        PackDetector<Pack.ResourcesSupplier> detector = new PackDetector<>(this.validator) {
            @Override
            protected Pack.ResourcesSupplier createZipPack(Path path) {
                FileSystem fs = path.getFileSystem();
                if (fs == FileSystems.getDefault() || fs instanceof LinkFileSystem) {
                    return new FilePackResources.FileResourcesSupplier(path);
                }
                return null;
            }

            @Override
            protected Pack.ResourcesSupplier createDirectoryPack(Path path) {
                return new PathPackResources.PathResourcesSupplier(path);
            }
        };

        List<Path> subFolders = PackFolderTree.discoverOrganizingFolders(this.folder, PackFolderTree.MAX_DEPTH);
        List<ForbiddenSymlinkInfo> symlinkWarnings = new ArrayList<>();
        for (Path subFolder : subFolders) {
            try (DirectoryStream<Path> stream = Files.newDirectoryStream(subFolder)) {
                for (Path entry : stream) {
                    Path fileName = entry.getFileName();
                    if (fileName == null) continue;
                    String name = fileName.toString();
                    if (name.startsWith(".")) continue;
                    // Skip nested organizing folders and unrelated non-pack files directly so
                    // vanilla's FolderRepositorySource.discoverPacks doesn't spam "Found non-pack entry".
                    boolean isZip = !Files.isDirectory(entry) && name.toLowerCase(Locale.ROOT).endsWith(".zip");
                    boolean isPackDir = !isZip && PackFolderTree.isPackDirectory(entry);
                    if (!isZip && !isPackDir) continue;

                    symlinkWarnings.clear();
                    Pack.ResourcesSupplier supplier;
                    try {
                        supplier = detector.detectPackResources(entry, symlinkWarnings);
                    } catch (IOException e) {
                        AuroraClient.LOGGER.warn("[ResourcePacks] failed to inspect nested pack {}: {}", entry, e.getMessage());
                        continue;
                    }
                    if (!symlinkWarnings.isEmpty() || supplier == null) continue;

                    String rel = PackFolderTree.relativePackPath(this.folder, entry);
                    if (rel.isEmpty() || !rel.contains("/")) continue;
                    PackLocationInfo info = new PackLocationInfo(
                            "file/" + rel,
                            Component.literal(name),
                            this.packSource,
                            Optional.empty());
                    try {
                        Pack pack = Pack.readMetaAndCreate(info, supplier, this.packType, DISCOVERED_PACK_SELECTION_CONFIG);
                        if (pack != null) {
                            consumer.accept(pack);
                        }
                    } catch (Exception e) {
                        AuroraClient.LOGGER.warn("[ResourcePacks] skipping unreadable nested pack {}: {}", rel, e.getMessage());
                    }
                }
            } catch (IOException e) {
                AuroraClient.LOGGER.warn("[ResourcePacks] failed to scan subfolder {}: {}", subFolder, e.getMessage());
            }
        }
    }
}
