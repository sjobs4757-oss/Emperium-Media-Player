package me.bright.videoplayer.mixin;

import me.bright.videoplayer.VideoPlayerMod;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Entity event 3 is the server telling the client that an entity died (Play On Kill). */
@Mixin(LivingEntity.class)
abstract class LivingEntityMixin {
    @Inject(method = "handleEntityEvent", at = @At("HEAD"))
    private void videoplayer$onEntityEvent(byte id, CallbackInfo ci) {
        if (id == 3) {
            VideoPlayerMod.onEntityDeath((LivingEntity) (Object) this);
        }
    }
}
