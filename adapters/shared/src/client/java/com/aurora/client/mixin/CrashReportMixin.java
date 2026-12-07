package com.aurora.client.mixin;

import com.aurora.client.health.CrashAttribution;
import com.aurora.client.health.CrashQuarantine;
import com.aurora.client.util.ModInfo;
import net.minecraft.CrashReport;
import net.minecraft.ReportType;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.nio.file.Path;
import java.util.List;

/**
 * Stack-based crash attribution hook (2026-12-06):
 * <ul>
 *   <li>Appends an {@code -- Aurora --} section to crash reports naming the
 *       attributed feature (if exactly one Aurora feature appears on the
 *       stack) or noting shared/multi-feature involvement.</li>
 *   <li>When a real crash report ({@link ReportType#CRASH}) is saved, writes
 *       Aurora's machine-level crash quarantine state synchronously so a single
 *       crashing feature is turned off automatically on the next launch.</li>
 * </ul>
 *
 * <p>Completely fail-soft: every hook catches {@link Throwable} so Aurora can
 * never interfere with Minecraft writing a crash report.
 */
@Mixin(CrashReport.class)
public abstract class CrashReportMixin {
    @Shadow @Final private String title;
    @Shadow @Final private Throwable exception;

    @Inject(method = "getDetails(Ljava/lang/StringBuilder;)V", at = @At("TAIL"))
    private void aurora$appendCrashSection(StringBuilder builder, CallbackInfo ci) {
        try {
            // CrashReport.preload() generates a dummy "Don't panic!" report at boot.
            if ("Don't panic!".equals(this.title)) return;
            CrashAttribution.Result result = CrashAttribution.analyze(this.exception);
            builder.append("\n");
            builder.append(CrashAttribution.formatCrashSection(result, ModInfo.version()));
        } catch (Throwable ignored) {
            // Never disrupt vanilla crash report formatting.
        }
    }

    @Inject(method = "saveToFile(Ljava/nio/file/Path;Lnet/minecraft/ReportType;Ljava/util/List;)Z", at = @At("RETURN"))
    private void aurora$recordCrashSuspect(Path saveFile, ReportType reportType, List<String> extraComments,
                                           CallbackInfoReturnable<Boolean> cir) {
        try {
            if (reportType != ReportType.CRASH) return;
            if ("Don't panic!".equals(this.title)) return;
            CrashAttribution.Result result = CrashAttribution.analyze(this.exception);
            if (!result.involved()) return;
            Path saved = Boolean.TRUE.equals(cir.getReturnValue()) ? saveFile : null;
            CrashQuarantine.recordCrash(result, saved);
        } catch (Throwable ignored) {
            // Never disrupt vanilla crash report persistence.
        }
    }
}
