package dev.comfyfluffy.spectrart.mixin;

import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(Minecraft.class)
public interface MinecraftAccessor {
    @Accessor("fps")
    static void spectrart$setFps(int fps) {
        throw new AssertionError();
    }
}
