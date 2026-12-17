package com.smd.toomanytinkers.client.model;

import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms;
import net.minecraft.client.renderer.block.model.ItemOverrideList;
import net.minecraft.client.renderer.block.model.SimpleBakedModel;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class TmtLazyModifierModelsTest {
    @Test void fixedOnlyReturnsOriginalMapWithoutWrapping() {
        Map<String, IBakedModel> fixed = new HashMap<>();
        IBakedModel haste = dummyModel();
        fixed.put("haste", haste);

        Map<String, IBakedModel> result = TmtLazyModifierModels.lazyMap(
                fixed, List.of(), (base, id) -> true, List::of);

        assertSame(fixed, result);
        assertSame(haste, result.get("haste"));
    }

    @Test void perMaterialModifiersResolveLazilyAndNeverRetainStrongReferences() {
        IBakedModel haste = dummyModel();
        Map<String, IBakedModel> fixed = new HashMap<>();
        fixed.put("haste", haste);

        List<String> requested = new ArrayList<>();
        AtomicInteger builds = new AtomicInteger();
        IBakedModel fortifyBase = dummyModel();
        Set<String> materials = Set.of("iron", "cobalt", "dark_steel");

        Map<String, IBakedModel> map = TmtLazyModifierModels.lazyMap(
                fixed,
                List.of(new TmtLazyModifierModels.PerMaterial(
                        "fortify", new ResourceLocation("tconstruct:items/pickaxe/mod_fortified"),
                        fortifyBase, id -> {
                            requested.add(id);
                            builds.incrementAndGet();
                            return dummyModel();
                        })),
                (base, id) -> materials.contains(id),
                () -> List.of("iron", "cobalt", "dark_steel"));

        // 构造和 containsKey 均不触发任何材质烘焙。
        assertTrue(requested.isEmpty());
        assertTrue(map.containsKey("haste"));
        assertTrue(map.containsKey("fortifyiron"));
        assertTrue(map.containsKey("fortifydark_steel"));
        assertFalse(map.containsKey("fortifyunknown"));
        assertFalse(map.containsKey("fortify"));
        assertTrue(requested.isEmpty());

        // 仅在真正 get 时才按需请求目标材质，且 map 本身不缓存强引用。
        assertSame(haste, map.get("haste"));
        assertTrue(requested.isEmpty());

        IBakedModel first = map.get("fortifyiron");
        assertNotNull(first);
        assertEquals(List.of("iron"), requested);

        IBakedModel second = map.get("fortifyiron");
        assertNotNull(second);
        assertNotSame(first, second);
        assertEquals(2, builds.get());

        // 未注册或无贴图材质返回 null 且不调用解析器。
        assertNull(map.get("fortifymissing"));
        assertEquals(2, builds.get());
    }

    @Test void baseModelFallbackIsTreatedAsAbsentLikeNativeModifierModel() {
        IBakedModel fortifyBase = dummyModel();
        IBakedModel valid = dummyModel();

        Map<String, IBakedModel> map = TmtLazyModifierModels.lazyMap(
                new HashMap<>(),
                List.of(new TmtLazyModifierModels.PerMaterial(
                        "fortify", new ResourceLocation("tconstruct:items/pickaxe/mod_fortified"),
                        fortifyBase, id -> id.equals("broken") ? fortifyBase : valid)),
                (base, id) -> id.equals("iron") || id.equals("broken"),
                () -> List.of("iron", "broken"));

        assertNull(map.get("fortifybroken"));
        assertSame(valid, map.get("fortifyiron"));
        assertEquals(1, map.entrySet().stream().count());
    }

    @Test void longerPrefixTakesPrecedenceAndFixedPutOverridesDynamic() {
        IBakedModel shortBase = dummyModel();
        IBakedModel longBase = dummyModel();
        IBakedModel shortModel = dummyModel();
        IBakedModel longModel = dummyModel();
        IBakedModel override = dummyModel();
        Set<String> materials = Set.of("iron", "_extrairon");

        Map<String, IBakedModel> map = TmtLazyModifierModels.lazyMap(
                new HashMap<>(),
                List.of(
                        new TmtLazyModifierModels.PerMaterial("fortify", new ResourceLocation("test:short"),
                                shortBase, id -> shortModel),
                        new TmtLazyModifierModels.PerMaterial("fortify_extra", new ResourceLocation("test:long"),
                                longBase, id -> longModel)),
                (base, id) -> materials.contains(id),
                () -> List.of("iron", "_extrairon"));

        // 优先匹配更长前缀 "fortify_extra" + "iron"，而非 "fortify" + "_extrairon"。
        assertSame(longModel, map.get("fortify_extrairon"));
        assertSame(shortModel, map.get("fortifyiron"));

        map.put("fortifyiron", override);
        assertSame(override, map.get("fortifyiron"));
    }

    @Test void overlappingPrefixFallbackMatchesBetweenGetAndEntrySet() {
        IBakedModel shortBase = dummyModel();
        IBakedModel longBase = dummyModel();
        IBakedModel shortModel = dummyModel();
        Set<String> materials = Set.of("iron", "_extrairon");

        Map<String, IBakedModel> map = TmtLazyModifierModels.lazyMap(
                new HashMap<>(),
                List.of(
                        new TmtLazyModifierModels.PerMaterial("fortify", new ResourceLocation("test:short"),
                                shortBase, id -> id.equals("_extrairon") ? shortModel : shortBase),
                        new TmtLazyModifierModels.PerMaterial("fortify_extra", new ResourceLocation("test:long"),
                                longBase, id -> longBase)),
                (base, id) -> materials.contains(id),
                () -> List.of("iron", "_extrairon"));

        // 长前缀回退为 base 时，get 与 entrySet 均应继续回退到短前缀。
        assertSame(shortModel, map.get("fortify_extrairon"));
        Map<String, IBakedModel> collected = new LinkedHashMap<>();
        for (Map.Entry<String, IBakedModel> entry : map.entrySet()) {
            collected.put(entry.getKey(), entry.getValue());
        }
        assertEquals(Map.of("fortify_extrairon", shortModel), collected);
    }

    @Test void validBaseTextureRejectsNullAndMissingnoVariants() {
        assertNull(TmtLazyModifierModels.validBaseTexture(dummyModel(null)));
        assertNull(TmtLazyModifierModels.validBaseTexture(dummyModel(dummySprite("missingno"))));
        assertNull(TmtLazyModifierModels.validBaseTexture(dummyModel(dummySprite("minecraft:missingno"))));
        assertEquals(
                new ResourceLocation("tconstruct:items/pickaxe/mod_fortified"),
                TmtLazyModifierModels.validBaseTexture(
                        dummyModel(dummySprite("tconstruct:items/pickaxe/mod_fortified"))));
    }

    @Test void isEmptyRemoveAndClearAvoidFullMaterialBaking() {
        IBakedModel haste = dummyModel();
        Map<String, IBakedModel> fixed = new HashMap<>();
        fixed.put("haste", haste);

        AtomicInteger availabilityChecks = new AtomicInteger();
        List<String> bakedIds = new ArrayList<>();
        IBakedModel fortifyBase = dummyModel();
        IBakedModel ironModel = dummyModel();
        IBakedModel cobaltModel = dummyModel();

        Map<String, IBakedModel> map = TmtLazyModifierModels.lazyMap(
                fixed,
                List.of(new TmtLazyModifierModels.PerMaterial(
                        "fortify", new ResourceLocation("tconstruct:items/pickaxe/mod_fortified"),
                        fortifyBase, id -> {
                            bakedIds.add(id);
                            return id.equals("iron") ? ironModel : cobaltModel;
                        })),
                (base, id) -> {
                    availabilityChecks.incrementAndGet();
                    return id.equals("iron") || id.equals("cobalt");
                },
                () -> List.of("iron", "cobalt", "dark_steel"));

        // fixed 非空时 isEmpty() O(1) 返回，不扫描材质也不烘焙。
        assertFalse(map.isEmpty());
        assertEquals(0, availabilityChecks.get());
        assertTrue(bakedIds.isEmpty());

        // 移除固定键不触发动态烘焙。
        assertSame(haste, map.remove("haste"));
        assertTrue(bakedIds.isEmpty());

        // fixed 为空时 isEmpty() 命中首个可用材质即短路，不烘焙。
        assertFalse(map.isEmpty());
        assertEquals(1, availabilityChecks.get());
        assertTrue(bakedIds.isEmpty());

        // 移除单个动态键仅解析该键，绝不触发全材质烘焙。
        assertNull(map.remove("fortifyunknown"));
        assertTrue(bakedIds.isEmpty());

        assertSame(ironModel, map.remove("fortifyiron"));
        assertEquals(List.of("iron"), bakedIds);
        assertFalse(map.containsKey("fortifyiron"));
        assertNull(map.get("fortifyiron"));
        assertTrue(map.containsKey("fortifycobalt"));

        // 重新 put 同名键后恢复可见。
        IBakedModel customIron = dummyModel();
        assertNull(map.put("fortifyiron", customIron));
        assertSame(customIron, map.get("fortifyiron"));

        // clear() 零烘焙清空，且后续 put 仍正常工作。
        map.clear();
        assertEquals(List.of("iron"), bakedIds);
        assertTrue(map.isEmpty());
        assertEquals(0, map.size());
        assertFalse(map.containsKey("fortifycobalt"));
        assertNull(map.get("fortifycobalt"));
        assertEquals(0, map.entrySet().stream().count());

        IBakedModel afterClear = dummyModel();
        map.put("custom", afterClear);
        assertFalse(map.isEmpty());
        assertEquals(1, map.size());
        assertSame(afterClear, map.get("custom"));
    }

    @Test void keySetAndToStringNeverTriggerMaterialBaking() {
        Map<String, IBakedModel> fixed = new LinkedHashMap<>();
        fixed.put("haste", dummyModel());

        AtomicInteger availabilityChecks = new AtomicInteger();
        AtomicInteger builds = new AtomicInteger();
        IBakedModel fortifyBase = dummyModel();

        Map<String, IBakedModel> map = TmtLazyModifierModels.lazyMap(
                fixed,
                List.of(new TmtLazyModifierModels.PerMaterial(
                        "fortify", new ResourceLocation("tconstruct:items/pickaxe/mod_fortified"),
                        fortifyBase, id -> {
                            builds.incrementAndGet();
                            return dummyModel();
                        })),
                (base, id) -> {
                    availabilityChecks.incrementAndGet();
                    return id.equals("iron") || id.equals("cobalt");
                },
                () -> List.of("iron", "cobalt", "dark_steel"));

        // toString() 不应扫描材质，也不应触发烘焙。
        String summary = map.toString();
        assertTrue(summary.contains("fixed=1"));
        assertTrue(summary.contains("fortify"));
        assertEquals(0, availabilityChecks.get());
        assertEquals(0, builds.get());

        // keySet 迭代、查询与删除均应零烘焙。
        Set<String> keys = map.keySet();
        assertEquals(List.of("haste", "fortifyiron", "fortifycobalt"), new ArrayList<>(keys));
        assertTrue(keys.contains("fortifyiron"));
        assertFalse(keys.contains("fortifydark_steel"));
        assertTrue(keys.remove("fortifyiron"));
        assertFalse(keys.remove("fortifyiron"));
        assertFalse(map.containsKey("fortifyiron"));
        assertNull(map.get("fortifyiron"));
        assertEquals(List.of("haste", "fortifycobalt"), new ArrayList<>(keys));

        // 通过 keySet 迭代器删除同样不触发烘焙。
        assertTrue(keys.removeIf(key -> key.equals("fortifycobalt")));
        assertEquals(List.of("haste"), new ArrayList<>(keys));
        assertEquals(0, builds.get());
    }

    @Test void resetStatsClearsLazyPerMaterialCounter() {
        TmtLazyModifierModels.resetStats();
        assertTrue(TmtLazyModifierModels.stats().startsWith("lazyPerMaterialModifiers=0, "));
    }

    private static IBakedModel dummyModel() {
        return dummyModel(null);
    }

    private static IBakedModel dummyModel(TextureAtlasSprite particle) {
        EnumMap<EnumFacing, List<BakedQuad>> faces = new EnumMap<>(EnumFacing.class);
        for (EnumFacing side : EnumFacing.VALUES) {
            faces.put(side, List.of());
        }
        return new SimpleBakedModel(List.of(), faces, false, false, particle,
                ItemCameraTransforms.DEFAULT, ItemOverrideList.NONE);
    }

    private static TextureAtlasSprite dummySprite(String iconName) {
        return new TextureAtlasSprite(iconName) { };
    }
}
