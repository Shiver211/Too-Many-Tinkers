package com.smd.toomanytinkers.mixin.client.hei;

import com.smd.toomanytinkers.client.render.NativeMaterialTextures;
import mezz.jei.render.IngredientRenderer;
import net.minecraft.client.renderer.block.model.BakedQuad;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

@Mixin(value = IngredientRenderer.class, remap = false)
public abstract class IngredientRendererMixin {
    // 旧版 HEI 没有图标帧缓冲，也没有此方法，因此允许零次注入。
    @Inject(method = "hasAnimatedSprite", at = @At("HEAD"), cancellable = true, require = 0)
    private static void tmt$keepManagedSpritesLive(List<BakedQuad> quads, CallbackInfoReturnable<Boolean> cir) {
        if (quads == null) return;
        for (BakedQuad quad : quads) {
            // 动态页的像素帧会释放或淘汰，帧数不能作为静态缓存依据。
            // 普通图标、书签与折叠组共享此判断，均需让托管材质继续逐帧绘制。
            if (NativeMaterialTextures.isManaged(quad.getSprite())) {
                cir.setReturnValue(true);
                return;
            }
        }
    }
}
