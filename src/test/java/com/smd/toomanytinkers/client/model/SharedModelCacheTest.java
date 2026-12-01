package com.smd.toomanytinkers.client.model;

import com.google.common.collect.ImmutableMap;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.util.EnumFacing;
import org.junit.jupiter.api.Test;
import pl.asie.foamfix.client.FoamyItemLayerModel;
import slimeknights.mantle.client.model.BakedWrapper;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class SharedModelCacheTest {
    @Test void allOwnersShareOneBudgetAndEvictedModelsCanRebuild() throws Exception {
        SharedModelCache cache = new SharedModelCache(8192);
        var first = cache.<String>scoped();
        var second = cache.<String>scoped();
        IBakedModel a = model(), b = model(), c = model();
        first.put("same", a);
        second.put("same", b);
        assertSame(a, first.getIfPresent("same"));
        assertSame(b, second.getIfPresent("same"));
        second.put("new", c);
        assertNull(first.getIfPresent("same"));
        assertEquals(2, cache.size());
        AtomicInteger generated = new AtomicInteger();
        assertSame(a, first.get("same", () -> { generated.incrementAndGet(); return a; }));
        assertSame(a, first.get("same", () -> { fail("缓存命中不应重建"); return null; }));
        assertEquals(1, generated.get());
        assertEquals(2, cache.size());
        cache.clear();
        assertNull(first.getIfPresent("same"));
        assertEquals(0, second.size());
    }

    @Test void failedGenerationDoesNotPoisonCache() throws Exception {
        var scope = new SharedModelCache(8192).<String>scoped();
        assertThrows(RuntimeException.class, () -> scope.get("key", () -> { throw new IllegalStateException("失败"); }));
        IBakedModel model = model();
        assertSame(model, scope.get("key", () -> model));
    }

    @Test void weighingWrappedColdFoamModelDoesNotGenerateGeometry() {
        var cold = new FoamyItemLayerModel.Dynamic3DItemModel(List.of());
        IBakedModel wrapper = new BakedWrapper.Perspective(cold, ImmutableMap.of());
        var scope = new SharedModelCache(8192).<String>scoped();
        scope.put("key", wrapper);
        assertSame(wrapper, scope.getIfPresent("key"));
        assertNull(cold.cache());
    }

    @Test void worldCleanupClearsEveryDelegateScope() {
        var first = NativeToolModelCaches.<String>delegateCache();
        var second = NativeToolModelCaches.<String>delegateCache();
        first.put("a", model());
        second.put("b", model());
        NativeToolModelCaches.clear();
        assertEquals(0, first.size());
        assertEquals(0, second.size());
    }

    @Test void addingOwnersCannotMultiplyTheGlobalLimit() {
        SharedModelCache cache = new SharedModelCache(8L * 1024 * 1024);
        IBakedModel model = model();
        for (int owner = 0; owner < 200; owner++) {
            var scope = cache.<Integer>scoped();
            for (int key = 0; key < 100; key++) scope.put(key, model);
        }
        assertEquals(2048, cache.size());
    }

    private static IBakedModel model() {
        return new InspectionModelFixture() {
            @Override public List<BakedQuad> getQuads(IBlockState state, EnumFacing side, long rand) { return List.of(); }
        };
    }
}
