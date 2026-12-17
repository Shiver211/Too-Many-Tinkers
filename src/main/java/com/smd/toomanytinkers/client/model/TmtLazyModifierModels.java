package com.smd.toomanytinkers.client.model;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.smd.toomanytinkers.client.render.NativeMaterialTextures;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.client.model.ItemLayerModel;
import net.minecraftforge.common.model.IModelState;
import slimeknights.tconstruct.library.TinkerRegistry;
import slimeknights.tconstruct.library.client.model.BakedMaterialModel;
import slimeknights.tconstruct.library.client.model.MaterialModel;
import slimeknights.tconstruct.library.materials.Material;
import slimeknights.tconstruct.library.modifiers.IModifier;

import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.Spliterator;
import java.util.Spliterators;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * 普通固定强化保持原生主图集烘焙；仅把 hasTexturePerMaterial() 强化改为按需查询，
 * 避免 ModifierModel.bakeModels 在启动阶段遍历全部材质并把结果永久强引用在 modifierParts 中。
 */
public final class TmtLazyModifierModels {
    private static final ResourceLocation MISSING_TEXTURE = new ResourceLocation("missingno");
    private static final AtomicLong LAZY_ENTRIES = new AtomicLong();
    private static final AtomicLong LOOKUPS = new AtomicLong();

    private TmtLazyModifierModels() { }

    public static Map<String, IBakedModel> bake(Map<String, String> models, IModelState state, VertexFormat format,
                                                Function<ResourceLocation, TextureAtlasSprite> textures) {
        Map<String, IBakedModel> fixed = new HashMap<>();
        if (models == null || models.isEmpty()) {
            return fixed;
        }
        List<PerMaterial> perMaterial = new ArrayList<>();
        for (Map.Entry<String, String> entry : models.entrySet()) {
            IModifier modifier = TinkerRegistry.getModifier(entry.getKey());
            if (modifier != null && modifier.hasTexturePerMaterial()) {
                ResourceLocation baseTexture = new ResourceLocation(entry.getValue());
                MaterialModel model = new MaterialModel(ImmutableList.of(baseTexture));
                BakedMaterialModel baked = model.bakeIt(state, format, textures);
                ResourceLocation resolvedBase = validBaseTexture(baked);
                if (resolvedBase == null) {
                    continue;
                }
                perMaterial.add(new PerMaterial(entry.getKey(), resolvedBase, baked, baked::getModelByIdentifier));
            } else {
                ItemLayerModel model = ItemLayerModel.INSTANCE.retexture(ImmutableMap.of("layer0", entry.getValue()));
                fixed.put(entry.getKey(), model.bake(state, format, textures));
            }
        }
        if (perMaterial.isEmpty()) {
            return fixed;
        }
        LAZY_ENTRIES.addAndGet(perMaterial.size());
        return lazyMap(fixed, perMaterial, TmtLazyModifierModels::isRenderableMaterial,
                TmtLazyModifierModels::allMaterialIds);
    }

    /** 原版 TextureMap.missingImage 的 iconName 是无命名空间的 "missingno"，须经 ResourceLocation 归一化比较。 */
    static ResourceLocation validBaseTexture(IBakedModel baked) {
        TextureAtlasSprite particle = baked.getParticleTexture();
        if (particle == null) {
            return null;
        }
        String iconName = particle.getIconName();
        if (iconName == null || iconName.isEmpty()) {
            return null;
        }
        ResourceLocation location = new ResourceLocation(iconName);
        return MISSING_TEXTURE.equals(location) ? null : location;
    }

    static Map<String, IBakedModel> lazyMap(Map<String, IBakedModel> fixed, List<PerMaterial> perMaterial,
                                            BiPredicate<ResourceLocation, String> materialAvailable,
                                            Supplier<List<String>> allMaterials) {
        if (perMaterial.isEmpty()) {
            return fixed;
        }
        List<PerMaterial> ordered = new ArrayList<>(perMaterial);
        ordered.sort(Comparator.comparingInt((PerMaterial entry) -> entry.prefix().length()).reversed());
        return new LazyModifierMap(fixed, List.copyOf(ordered), materialAvailable, allMaterials);
    }

    private static boolean isRenderableMaterial(ResourceLocation baseTexture, String identifier) {
        Material material = TinkerRegistry.getMaterial(identifier);
        if (material == Material.UNKNOWN || !identifier.equals(material.getIdentifier())) {
            return false;
        }
        return material.renderInfo != null
                || NativeMaterialTextures.exists(new ResourceLocation(baseTexture + "_" + identifier));
    }

    private static List<String> allMaterialIds() {
        List<String> ids = new ArrayList<>();
        for (Material material : TinkerRegistry.getAllMaterials()) {
            ids.add(material.getIdentifier());
        }
        return ids;
    }

    /** 主图集重载开始时清零当前代次的按材质强化计数；累计查询次数随会话保留。 */
    public static void resetStats() {
        LAZY_ENTRIES.set(0);
    }

    public static String stats() {
        return "lazyPerMaterialModifiers=" + LAZY_ENTRIES.get() + ", lazyModifierLookups=" + LOOKUPS.get();
    }

    record PerMaterial(String prefix, ResourceLocation baseTexture, IBakedModel base,
                       Function<String, IBakedModel> resolver) { }

    /**
     * 按需解析 hasTexturePerMaterial() 强化的 Map 视图。
     * <p>
     * {@link #containsKey(Object)}、{@link #isEmpty()}、{@link #size()}、{@link #keySet()} 与
     * {@link #toString()} 故意不触发材质烘焙，仅基于候选材质可用性或元数据判断；在有效底图的正常 TMT 运行时中
     * 与 {@link #get(Object)}/{@link #entrySet()} 一致，若自定义 resolver 返回 null 或回退为 base，
     * {@link #size()} 为上界估算且 {@link #entrySet()} 迭代会遵循与 {@link #get(Object)} 相同的多前缀回退顺序。
     */
    private static final class LazyModifierMap extends AbstractMap<String, IBakedModel> {
        private final Map<String, IBakedModel> fixed;
        private final List<PerMaterial> perMaterial;
        private final BiPredicate<ResourceLocation, String> materialAvailable;
        private final Supplier<List<String>> allMaterials;
        private boolean cleared;
        private Set<String> removed;

        private LazyModifierMap(Map<String, IBakedModel> fixed, List<PerMaterial> perMaterial,
                                BiPredicate<ResourceLocation, String> materialAvailable,
                                Supplier<List<String>> allMaterials) {
            this.fixed = fixed;
            this.perMaterial = perMaterial;
            this.materialAvailable = materialAvailable;
            this.allMaterials = allMaterials;
        }

        private boolean isDynamicBlocked(String name) {
            return cleared || (removed != null && removed.contains(name));
        }

        private void markRemoved(String name) {
            if (removed == null) {
                removed = new HashSet<>();
            }
            removed.add(name);
        }

        private boolean hasDynamicCandidate(String name) {
            for (PerMaterial entry : perMaterial) {
                String prefix = entry.prefix();
                if (name.length() <= prefix.length() || !name.startsWith(prefix)) {
                    continue;
                }
                String materialId = name.substring(prefix.length());
                if (materialAvailable.test(entry.baseTexture(), materialId)) {
                    return true;
                }
            }
            return false;
        }

        private IBakedModel resolveDynamic(String name) {
            for (PerMaterial entry : perMaterial) {
                String prefix = entry.prefix();
                if (name.length() <= prefix.length() || !name.startsWith(prefix)) {
                    continue;
                }
                String materialId = name.substring(prefix.length());
                if (!materialAvailable.test(entry.baseTexture(), materialId)) {
                    continue;
                }
                IBakedModel resolved = entry.resolver().apply(materialId);
                if (resolved != null && resolved != entry.base()) {
                    LOOKUPS.incrementAndGet();
                    return resolved;
                }
            }
            return null;
        }

        @Override
        public IBakedModel get(Object key) {
            IBakedModel direct = fixed.get(key);
            if (direct != null || fixed.containsKey(key)) {
                return direct;
            }
            if (!(key instanceof String name) || isDynamicBlocked(name)) {
                return null;
            }
            return resolveDynamic(name);
        }

        @Override
        public boolean containsKey(Object key) {
            if (fixed.containsKey(key)) {
                return true;
            }
            if (!(key instanceof String name) || isDynamicBlocked(name)) {
                return false;
            }
            return hasDynamicCandidate(name);
        }

        @Override
        public boolean isEmpty() {
            if (!fixed.isEmpty()) {
                return false;
            }
            if (cleared) {
                return true;
            }
            List<String> materials = allMaterials.get();
            for (PerMaterial entry : perMaterial) {
                for (String materialId : materials) {
                    String fullKey = entry.prefix() + materialId;
                    if ((removed != null && removed.contains(fullKey))
                            || !materialAvailable.test(entry.baseTexture(), materialId)) {
                        continue;
                    }
                    return false;
                }
            }
            return true;
        }

        @Override
        public IBakedModel put(String key, IBakedModel value) {
            if (removed != null) {
                removed.remove(key);
            }
            return fixed.put(key, value);
        }

        @Override
        public IBakedModel remove(Object key) {
            if (fixed.containsKey(key)) {
                IBakedModel previous = fixed.remove(key);
                if (key instanceof String name && !isDynamicBlocked(name) && hasDynamicCandidate(name)) {
                    markRemoved(name);
                }
                return previous;
            }
            if (!(key instanceof String name) || isDynamicBlocked(name) || !hasDynamicCandidate(name)) {
                return null;
            }
            IBakedModel previous = resolveDynamic(name);
            markRemoved(name);
            return previous;
        }

        @Override
        public void clear() {
            fixed.clear();
            cleared = true;
            if (removed != null) {
                removed.clear();
            }
        }

        @Override
        public Set<String> keySet() {
            return new AbstractSet<>() {
                @Override
                public int size() {
                    return LazyModifierMap.this.size();
                }

                @Override
                public boolean isEmpty() {
                    return LazyModifierMap.this.isEmpty();
                }

                @Override
                public boolean contains(Object o) {
                    return LazyModifierMap.this.containsKey(o);
                }

                @Override
                public boolean remove(Object o) {
                    if (fixed.containsKey(o)) {
                        fixed.remove(o);
                        if (o instanceof String name && !isDynamicBlocked(name) && hasDynamicCandidate(name)) {
                            markRemoved(name);
                        }
                        return true;
                    }
                    if (!(o instanceof String name) || isDynamicBlocked(name) || !hasDynamicCandidate(name)) {
                        return false;
                    }
                    markRemoved(name);
                    return true;
                }

                @Override
                public void clear() {
                    LazyModifierMap.this.clear();
                }

                @Override
                public Iterator<String> iterator() {
                    Iterator<String> fixedIterator = fixed.keySet().iterator();
                    Iterator<String> dynamicIterator = dynamicKeys().iterator();
                    return new Iterator<>() {
                        private String lastKey;
                        private boolean fromFixed;
                        private boolean canRemove;

                        @Override
                        public boolean hasNext() {
                            return fixedIterator.hasNext() || dynamicIterator.hasNext();
                        }

                        @Override
                        public String next() {
                            if (fixedIterator.hasNext()) {
                                lastKey = fixedIterator.next();
                                fromFixed = true;
                                canRemove = true;
                                return lastKey;
                            }
                            lastKey = dynamicIterator.next();
                            fromFixed = false;
                            canRemove = true;
                            return lastKey;
                        }

                        @Override
                        public void remove() {
                            if (!canRemove) {
                                throw new IllegalStateException();
                            }
                            canRemove = false;
                            if (fromFixed) {
                                fixedIterator.remove();
                                if (lastKey != null && !isDynamicBlocked(lastKey) && hasDynamicCandidate(lastKey)) {
                                    markRemoved(lastKey);
                                }
                            } else {
                                markRemoved(lastKey);
                            }
                        }
                    };
                }
            };
        }

        @Override
        public String toString() {
            List<String> prefixes = new ArrayList<>(perMaterial.size());
            for (PerMaterial entry : perMaterial) {
                prefixes.add(entry.prefix());
            }
            return "LazyModifierMap{fixed=" + fixed.size()
                    + ", perMaterial=" + prefixes
                    + ", cleared=" + cleared
                    + ", removed=" + (removed == null ? 0 : removed.size()) + "}";
        }

        @Override
        public Set<Entry<String, IBakedModel>> entrySet() {
            return new AbstractSet<>() {
                @Override
                public int size() {
                    return fixed.size() + dynamicKeys().size();
                }

                @Override
                public boolean isEmpty() {
                    return LazyModifierMap.this.isEmpty();
                }

                @Override
                public void clear() {
                    LazyModifierMap.this.clear();
                }

                @Override
                public Spliterator<Entry<String, IBakedModel>> spliterator() {
                    // size() 不提前触发全材质烘焙；流操作按实际可解析项迭代。
                    return Spliterators.spliteratorUnknownSize(iterator(), Spliterator.DISTINCT | Spliterator.NONNULL);
                }

                @Override
                public Iterator<Entry<String, IBakedModel>> iterator() {
                    Iterator<Entry<String, IBakedModel>> fixedIterator = fixed.entrySet().iterator();
                    Iterator<String> dynamicIterator = dynamicKeys().iterator();
                    return new Iterator<>() {
                        private Entry<String, IBakedModel> next;

                        private void advance() {
                            if (next != null) {
                                return;
                            }
                            if (fixedIterator.hasNext()) {
                                next = fixedIterator.next();
                                return;
                            }
                            while (dynamicIterator.hasNext()) {
                                String fullKey = dynamicIterator.next();
                                IBakedModel resolved = resolveDynamic(fullKey);
                                if (resolved != null) {
                                    next = new SimpleImmutableEntry<>(fullKey, resolved);
                                    return;
                                }
                            }
                        }

                        @Override
                        public boolean hasNext() {
                            advance();
                            return next != null;
                        }

                        @Override
                        public Entry<String, IBakedModel> next() {
                            advance();
                            if (next == null) {
                                throw new NoSuchElementException();
                            }
                            Entry<String, IBakedModel> current = next;
                            next = null;
                            return current;
                        }
                    };
                }
            };
        }

        private Set<String> dynamicKeys() {
            if (cleared) {
                return Set.of();
            }
            Set<String> keys = new LinkedHashSet<>();
            List<String> materials = allMaterials.get();
            for (PerMaterial entry : perMaterial) {
                for (String materialId : materials) {
                    String fullKey = entry.prefix() + materialId;
                    if (fixed.containsKey(fullKey) || (removed != null && removed.contains(fullKey))
                            || keys.contains(fullKey)) {
                        continue;
                    }
                    if (materialAvailable.test(entry.baseTexture(), materialId)) {
                        keys.add(fullKey);
                    }
                }
            }
            return keys;
        }
    }
}
