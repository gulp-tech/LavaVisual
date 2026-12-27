package tech.gulp.lavavisual.mixin;

import com.mojang.blaze3d.platform.FramerateLimitTracker;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

// Vanilla caps the frame rate at 60 while any screen is open outside a world, whatever Max Framerate
@Mixin(FramerateLimitTracker.class)
public abstract class FramerateLimitTrackerMixin {
    /** The value the tracker returns for a screen outside a world, in every version LavaVisual supports. */
    private static final int MENU_LIMIT = 60;

    @Inject(method = "getFramerateLimit", at = @At("RETURN"), cancellable = true)
    private void lavavisual$fullRateInMenu(CallbackInfoReturnable<Integer> cir) {
        if (!tech.gulp.lavavisual.ui.MenuRate.menu()) return;
        Minecraft client = Minecraft.getInstance();
        if (client == null || client.options == null || client.level != null) return;
        int limit = client.options.framerateLimit().get();
        if (limit > MENU_LIMIT && cir.getReturnValueI() == MENU_LIMIT) cir.setReturnValue(limit);
    }
}
