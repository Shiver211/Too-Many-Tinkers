package com.smd.toomanytinkers.mixin.client.tconstruct;

import com.smd.toomanytinkers.client.model.TmtLazyModifierModels;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.common.model.IModelState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import slimeknights.tconstruct.library.client.model.ModifierModel;

import java.util.Map;
import java.util.function.Function;

@Mixin(value = ModifierModel.class, remap = false)
public abstract class ModifierModelMixin {
    @Shadow private Map<String, String> models;

    @Inject(method = "bakeModels", at = @At("HEAD"), cancellable = true)
    private void tmt$lazyPerMaterialModifiers(IModelState state, VertexFormat format,
                                              Function<ResourceLocation, TextureAtlasSprite> bakedTextureGetter,
                                              CallbackInfoReturnable<Map<String, IBakedModel>> cir) {
        cir.setReturnValue(TmtLazyModifierModels.bake(models, state, format, bakedTextureGetter));
    }
}
