package com.smd.toomanytinkers.mixin.client.tconstruct;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import slimeknights.tconstruct.library.client.model.BakedMaterialModel;

@Mixin(value = BakedMaterialModel.class, remap = false)
public abstract class BakedMaterialModelMixin {
    @ModifyArg(method = "<init>", at = @At(value = "INVOKE",
            target = "Lgnu/trove/map/hash/THashMap;<init>(I)V"), index = 0, require = 1)
    private int tmt$allocatePartsOnDemand(int materialCount) {
        // Evo 的每个包装模型也会调用此构造器，但从不使用继承的 parts 表。
        // 需要 addMaterialModel 的调用方仍可正常扩容，不能按全材质数量预分配空表。
        return 0;
    }
}
