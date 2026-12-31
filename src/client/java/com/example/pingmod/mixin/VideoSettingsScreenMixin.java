package com.example.pingmod.mixin;

import com.example.pingmod.PingMod;
import com.example.pingmod.client.VisibilityConfig;
import com.example.pingmod.client.ParticleCullingConfig;
import com.example.pingmod.mixin.accessor.OptionsSubScreenAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.network.chat.Component;
import java.util.List;
import net.minecraft.client.gui.components.OptionsList;
import net.minecraft.client.gui.screens.options.VideoSettingsScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(VideoSettingsScreen.class)
abstract class VideoSettingsScreenMixin {
    @Inject(method = "addOptions", require = 0, at = @At("TAIL"))
    private void pingmod$addPerformanceOptions(CallbackInfo ci) {
        try {
            pingmod$appendOptions();
        } catch (RuntimeException | IncompatibleClassChangeError failure) {
            PingMod.LOGGER.warn("Could not add Carbon video settings. Use the title-screen settings instead.", failure);
        }
    }

    private void pingmod$appendOptions() {
        OptionsList list = ((OptionsSubScreenAccessor) (Object) this).pingmod$getList();
        if (list == null) {
            return;
        }

        OptionInstance<Boolean> particleOption = OptionInstance.createBoolean(
            "options.pingmod.particleCulling",
            ParticleCullingConfig.isEnabled(),
            ParticleCullingConfig::setEnabled
        );
        OptionInstance<Boolean> blockEntityOption = OptionInstance.createBoolean(
            "options.pingmod.blockEntityCulling",
            VisibilityConfig.isBlockEntityCullingEnabled(),
            VisibilityConfig::setBlockEntityCullingEnabled
        );
        OptionInstance<Boolean> mobOption = OptionInstance.createBoolean(
            "options.pingmod.mobOcclusion",
            VisibilityConfig.isMobOcclusionEnabled(),
            VisibilityConfig::setMobOcclusionEnabled
        );

        list.addSmall(List.of(new StringWidget(310, 20, Component.translatable("options.pingmod.sodiumPage"), Minecraft.getInstance().font)));
        OptionInstance<Boolean> leafOption = OptionInstance.createBoolean(
            "Leaf Culling",
            VisibilityConfig.isLeafCullingEnabled(),
            VisibilityConfig::setLeafCullingEnabled
        );
        if (VisibilityConfig.isSixFaceAvailable()) {
            OptionInstance<Boolean> sixFaceOption = OptionInstance.createBoolean(
                "options.pingmod.sixFaceBlockCheck",
                VisibilityConfig.isSixFaceBlockCheckEnabled(),
                VisibilityConfig::setSixFaceBlockCheckEnabled
            );
            list.addSmall(sixFaceOption, leafOption);
            list.addBig(OptionInstance.createBoolean(
                "options.pingmod.cameraBlockCulling",
                VisibilityConfig.isCameraBlockCullingEnabled(),
                VisibilityConfig::setCameraBlockCullingEnabled
            ));
        } else {
            list.addBig(leafOption);
        }
        list.addSmall(blockEntityOption, mobOption);
        OptionInstance<Integer> particleDistance = new OptionInstance<>(
            "Particle Distance",
            OptionInstance.noTooltip(),
            (caption, value) -> Component.literal("Particle Distance: " + value + " chunks"),
            new OptionInstance.IntRange(1, 128),
            ParticleCullingConfig.getDistanceChunks(),
            ParticleCullingConfig::setDistanceChunks
        );
        list.addSmall(particleOption, particleDistance);
    }
}
