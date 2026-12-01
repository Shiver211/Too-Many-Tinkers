package com.smd.toomanytinkers.client.model;

import com.google.common.cache.AbstractCache;
import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import net.minecraft.client.renderer.block.model.IBakedModel;

import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

/** Evo 所有代理模型共用预算；保留原 key 的 equals 语义，不让每个部件另存上千个模型。 */
public final class SharedModelCache {
    private static final int MIN_WEIGHT = 4096;
    private final Cache<Key, IBakedModel> models;

    SharedModelCache(long budget) {
        models = CacheBuilder.newBuilder().concurrencyLevel(1).maximumWeight(budget)
                .weigher((Key key, IBakedModel model) -> (int) Math.min(Integer.MAX_VALUE,
                        Math.max(MIN_WEIGHT, BakedModelInspection.estimatedWeight(model))))
                .expireAfterAccess(1, TimeUnit.MINUTES).build();
    }

    public <K> Cache<K, IBakedModel> scoped() { return new Scope<>(); }
    public void clear() { models.invalidateAll(); models.cleanUp(); }
    public long size() { return models.size(); }

    private final class Scope<K> extends AbstractCache<K, IBakedModel> {
        // 单独的标识不反向持有附属缓存和渲染上下文。
        private final Object owner = new Object();

        @Override public IBakedModel getIfPresent(Object key) {
            return models.getIfPresent(new Key(owner, key));
        }
        @Override public IBakedModel get(K key, Callable<? extends IBakedModel> loader) throws ExecutionException {
            return models.get(new Key(owner, key), loader);
        }
        @Override public void put(K key, IBakedModel value) { models.put(new Key(owner, key), value); }
        @Override public void invalidate(Object key) { models.invalidate(new Key(owner, key)); }
        @Override public void invalidateAll() {
            models.asMap().keySet().removeIf(key -> key.owner == owner);
        }
        @Override public long size() {
            return models.asMap().keySet().stream().filter(key -> key.owner == owner).count();
        }
        @Override public void cleanUp() { models.cleanUp(); }
    }

    private record Key(Object owner, Object key) { }
}
