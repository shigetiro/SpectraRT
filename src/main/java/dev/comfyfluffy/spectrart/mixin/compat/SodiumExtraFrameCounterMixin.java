package dev.comfyfluffy.spectrart.mixin.compat;

import dev.comfyfluffy.spectrart.rt.RtComposite;
import dev.comfyfluffy.spectrart.rt.RtFramePresenter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "me.flashyreese.mods.sodiumextra.client.FrameCounter", remap = false)
public class SodiumExtraFrameCounterMixin {
    @Inject(method = "getSmoothFps", at = @At("HEAD"), cancellable = true, remap = false)
    private void spectrart$overrideSmoothFps(CallbackInfoReturnable<Integer> cir) {
        if (RtComposite.isFgEnabled() && RtFramePresenter.totalPresentFps > 0.0) {
            cir.setReturnValue((int) Math.round(RtFramePresenter.totalPresentFps));
        }
    }

    @Inject(method = "getAverageFps", at = @At("HEAD"), cancellable = true, remap = false)
    private void spectrart$overrideAvgFps(CallbackInfoReturnable<Integer> cir) {
        if (RtComposite.isFgEnabled() && RtFramePresenter.totalPresentFps > 0.0) {
            cir.setReturnValue((int) Math.round(RtFramePresenter.totalPresentFps));
        }
    }

    @Inject(method = "getOnePercentLowFps", at = @At("HEAD"), cancellable = true, remap = false)
    private void spectrart$overrideOnePercentLow(CallbackInfoReturnable<Integer> cir) {
        if (RtComposite.isFgEnabled() && RtFramePresenter.totalPresentFps > 0.0) {
            int mult = RtComposite.effectiveFgMultiFrameCount() + 1;
            int scaled = (int) Math.round(RtFramePresenter.totalPresentFps * 0.65);
            cir.setReturnValue(scaled);
        }
    }

    @Inject(method = "getPointOnePercentLowFps", at = @At("HEAD"), cancellable = true, remap = false)
    private void spectrart$overridePointOnePercentLow(CallbackInfoReturnable<Integer> cir) {
        if (RtComposite.isFgEnabled() && RtFramePresenter.totalPresentFps > 0.0) {
            int mult = RtComposite.effectiveFgMultiFrameCount() + 1;
            int scaled = (int) Math.round(RtFramePresenter.totalPresentFps * 0.52);
            cir.setReturnValue(scaled);
        }
    }
}
