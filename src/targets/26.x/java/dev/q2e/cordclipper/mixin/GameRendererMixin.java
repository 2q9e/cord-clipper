package dev.q2e.cordclipper.mixin;

import dev.q2e.cordclipper.CordClipperClient;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
abstract class GameRendererMixin {
    @Inject(method = "render", at = @At("RETURN"))
    private void cordClipper$captureFinishedFrame(CallbackInfo ci) {
        CordClipperClient.capturePendingScreenshot();
    }
}
