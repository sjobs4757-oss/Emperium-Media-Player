package me.bright.videoplayer.mixin;

import me.bright.videoplayer.VideoPlayerConfig;
import me.bright.videoplayer.VideoPlayerMod;
import me.friwi.jcefmaven.CefAppBuilder;
import org.cef.CefApp;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Adds Chromium start-up flags to MCEF Modern, which has no setting for them.
 * By default the embedded browser runs without GPU acceleration: Chromium's GPU
 * process can crash the whole game on some graphics setups, and software
 * rendering is plenty for video at these sizes. Set {@code browserGpu} to true in config/videoplayer.json to
 * turn acceleration back on.
 *
 * <p>Optional ({@code require = 0}, {@code @Pseudo}): if a different MCEF Modern
 * changes this code, the flags are simply not added.
 */
@Pseudo
@Mixin(targets = "net.dimaskama.mcef.impl.MCEFApiImpl", remap = false)
abstract class McefStartupMixin {
    @Redirect(
        method = "<init>",
        at = @At(value = "INVOKE", target = "Lme/friwi/jcefmaven/CefAppBuilder;build()Lorg/cef/CefApp;", remap = false),
        remap = false,
        require = 0
    )
    private CefApp videoplayer$addChromiumFlags(CefAppBuilder builder) throws Exception {
        VideoPlayerConfig config = VideoPlayerMod.config();
        if (config == null || !config.browserGpu) {
            builder.addJcefArgs("--disable-gpu", "--disable-gpu-compositing");
            VideoPlayerMod.LOGGER.info("Starting the embedded browser without GPU acceleration "
                + "(set browserGpu to true in config/videoplayer.json to change this).");
        }
        return builder.build();
    }
}
