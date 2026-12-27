package com.example.pingmod.mixin;

import com.example.pingmod.client.MemoryConfig;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.OptionInstance;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

// In 26.3 this is the options.txt writer. Leave live option reads and server packets alone.
@Pseudo
@Mixin(targets = "net.minecraft.client.Options$3")
abstract class RenderDistanceSaveMixin {
    @ModifyExpressionValue(
        method = "process(Ljava/lang/String;Lnet/minecraft/client/OptionInstance;)V",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/OptionInstance;get()Ljava/lang/Object;"),
        require = 0
    )
    private Object pingmod$savePreferredDistance(Object value, String key, OptionInstance<?> option) {
        if ("renderDistance".equals(key) && value instanceof Integer distance) {
            return MemoryConfig.distanceForSave(distance);
        }
        return value;
    }
}
