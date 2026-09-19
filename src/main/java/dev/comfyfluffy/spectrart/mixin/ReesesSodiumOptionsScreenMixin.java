package dev.comfyfluffy.spectrart.mixin;

import dev.comfyfluffy.spectrart.client.gui.SpectraRtPacksScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "me.flashyreese.mods.reeses_sodium_options.client.gui.SodiumVideoOptionsScreen", remap = false)
public abstract class ReesesSodiumOptionsScreenMixin extends net.minecraft.client.gui.screens.Screen {

    protected ReesesSodiumOptionsScreenMixin(Component component) {
        super(component);
    }

    @Inject(method = "init", at = @At("TAIL"))
    private void spectrart$addShaderPacksButton(CallbackInfo ci) {
        this.addRenderableWidget(Button.builder(Component.literal("Shader Packs..."), btn -> {
            Minecraft.getInstance().setScreenAndShow(new SpectraRtPacksScreen(this));
        }).bounds(6, this.height - 26, 120, 20).build());
    }
}