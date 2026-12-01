package com.smd.toomanytinkers.client.model;

import com.google.common.cache.Cache;
import net.minecraft.client.renderer.block.model.IBakedModel;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

/** 原生组合缓存的生命周期，以及 Evo 代理模型的共享内存预算。 */
public final class NativeToolModelCaches {
    // 最多 2048 项、8 MiB 估算模型权重，所有 Evo 代理共用，不随部件数量倍增。
    private static final SharedModelCache DELEGATES = new SharedModelCache(8L * 1024 * 1024);
    private static final Set<Cache<?, ?>> CACHES = Collections.newSetFromMap(new WeakHashMap<>());
    private static final Set<RenderContext> CONTEXTS = Collections.newSetFromMap(new WeakHashMap<>());
    private static long invalidations;

    private NativeToolModelCaches() { }

    public static synchronized void register(Cache<?, ?> cache) { CACHES.add(cache); }

    public static <K> Cache<K, IBakedModel> delegateCache() { return DELEGATES.scoped(); }

    public static synchronized void registerContext(RenderContext context) { CONTEXTS.add(context); }

    public static synchronized void clear() {
        DELEGATES.clear();
        for (Cache<?, ?> cache : CACHES) {
            cache.invalidateAll();
            cache.cleanUp();
        }
        for (RenderContext context : CONTEXTS) context.tmt$clearContext();
        invalidations++;
    }

    public static synchronized String stats() {
        long models = 0;
        for (Cache<?, ?> cache : CACHES) models += cache.size();
        return "nativeToolCaches=" + CACHES.size() + ", nativeToolModels=" + models
                + ", boundedDelegateModels=" + DELEGATES.size()
                + ", nativeRenderContexts=" + CONTEXTS.size()
                + ", nativeToolInvalidations=" + invalidations;
    }

    /** 注册实现者本身的弱引用，不保存捕获模型/世界的清理 lambda。 */
    public interface RenderContext {
        void tmt$clearContext();
    }
}
