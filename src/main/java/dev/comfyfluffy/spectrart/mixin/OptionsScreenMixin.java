package dev.comfyfluffy.spectrart.mixin;

import dev.comfyfluffy.spectrart.client.gui.SpectraRtPacksScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.options.OptionsScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Injects a clean "Shader Packs..." button into the bottom row of the Options screen
 * next to the "Done" button, avoiding all widget grid collisions.
 */
@Mixin(OptionsScreen.class)
public abstract class OptionsScreenMixin extends Screen {

    protected OptionsScreenMixin(Component component) {
        super(component);
    }

    @Inject(method = "init", at = @At("TAIL"))
    private void spectrart$addShaderPacksButtonToOptions(CallbackInfo ci) {
        int doneY = this.height - 28;
        AbstractWidget doneWidget = null;

        for (var child : this.children()) {
            if (child instanceof AbstractWidget w) {
                if (w.getMessage().equals(CommonComponents.GUI_DONE)) {
                    doneWidget = w;
                    doneY = w.getY();
                    break;
                }
            }
        }

        int btnWidth = 150;
        int leftX = this.width / 2 - 155;
        int rightX = this.width / 2 + 5;

        if (doneWidget != null) {
            // Resize and move Done to the right
            doneWidget.setX(rightX);
            doneWidget.setWidth(btnWidth);
        }

        // Place Shader Packs... to the left of Done
        this.addRenderableWidget(Button.builder(Component.literal("Shader Packs..."), btn -> {
            Minecraft.getInstance().setScreenAndShow(new SpectraRtPacksScreen(this));
        }).bounds(leftX, doneY, btnWidth, 20).build());
    }
}
