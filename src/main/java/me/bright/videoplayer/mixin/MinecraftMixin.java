package me.bright.videoplayer.mixin;

import me.bright.videoplayer.VideoPlayerMod;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** Swaps the vanilla pause/chat screens for ones that show the video window on top. */
@Mixin(Minecraft.class)
abstract class MinecraftMixin {
    @ModifyVariable(method = "setScreen", at = @At("HEAD"), argsOnly = true)
    private Screen videoplayer$replaceScreen(Screen screen) {
        return VideoPlayerMod.replaceScreen(screen);
    }
}
