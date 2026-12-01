package com.smd.toomanytinkers.client.texture;

import net.minecraft.client.renderer.texture.PngSizeInfo;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.client.resources.data.AnimationFrame;
import net.minecraft.client.resources.data.AnimationMetadataSection;
import net.minecraft.client.resources.data.IMetadataSection;
import net.minecraft.util.ResourceLocation;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class SourceTextureCacheTest {
    private static final ResourceLocation BASE = new ResourceLocation("test:part");
    private static final ResourceLocation FILE = NativeSpriteLoader.textureFile(BASE);

    @Test void repeatedPngReadsShareOnlyCompressedBytes() throws Exception {
        Resources resources = new Resources();
        resources.files.put(FILE, png(0xff123456));
        SourceTextureCache cache = new SourceTextureCache(resources);
        assertTrue(cache.exists(FILE));
        try (IResource header = cache.open(FILE)) {
            assertEquals(2, PngSizeInfo.makeFromResource(header).pngWidth);
        }
        try (IResource first = cache.open(FILE); IResource second = cache.open(FILE)) {
            BufferedImage a = ImageIO.read(first.getInputStream());
            a.setRGB(0, 0, 0);
            assertEquals(0xff123456, ImageIO.read(second.getInputStream()).getRGB(0, 0));
        }
        assertEquals(1, resources.reads);
        assertEquals(1, resources.closes);
        assertTrue(cache.bytes() < 1024);
    }

    @Test void missingQueriesAreCachedAndReloadFindsNewResource() throws Exception {
        Resources resources = new Resources();
        SourceTextureCache cache = new SourceTextureCache(resources);
        assertFalse(cache.exists(FILE));
        assertFalse(cache.exists(FILE));
        assertThrows(FileNotFoundException.class, () -> cache.open(FILE));
        assertEquals(1, resources.reads);
        resources.files.put(FILE, png(-1));
        cache.clear();
        assertEquals(0, cache.bytes());
        assertTrue(cache.exists(FILE));
        assertEquals(2, resources.reads);
    }

    @Test void lruAndOversizedFilesRespectByteBudget() throws Exception {
        Resources resources = new Resources();
        ResourceLocation second = new ResourceLocation("test:textures/other.png");
        resources.files.put(FILE, png(-1));
        resources.files.put(second, png(-1));
        SourceTextureCache cache = new SourceTextureCache(resources, 400);
        assertTrue(cache.exists(FILE));
        assertTrue(cache.exists(second));
        assertTrue(cache.bytes() <= 400);
        assertEquals(1, cache.size());
        assertTrue(cache.exists(FILE));
        assertEquals(3, resources.reads);
        cache.clear();
        resources.files.put(FILE, new byte[1000]);
        try (IResource opened = cache.open(FILE)) { assertEquals(1000, opened.getInputStream().readAllBytes().length); }
        assertEquals(0, cache.bytes());
        assertEquals(0, cache.size());
    }

    @Test void cachedAnimationMetadataAndStreamsRemainUsable() throws Exception {
        Resources resources = new Resources();
        resources.files.put(FILE, png(-1));
        resources.animation = new AnimationMetadataSection(List.of(new AnimationFrame(0, 3)), 2, 2, 3, true);
        SourceTextureCache cache = new SourceTextureCache(resources);
        try (IResource first = cache.open(FILE); IResource second = cache.open(FILE)) {
            assertSame(resources.animation, first.getMetadata("animation"));
            assertTrue(first.hasMetadata());
            assertArrayEquals(first.getInputStream().readAllBytes(), second.getInputStream().readAllBytes());
        }
        assertEquals(1, resources.reads);
    }

    @Test void clearingWhileReadingDoesNotPublishOldResource() throws Exception {
        Resources resources = new Resources();
        resources.files.put(FILE, png(-1));
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch resume = new CountDownLatch(1);
        resources.beforeRead = () -> {
            entered.countDown();
            try { assertTrue(resume.await(5, TimeUnit.SECONDS)); }
            catch (InterruptedException exception) { throw new AssertionError(exception); }
        };
        SourceTextureCache cache = new SourceTextureCache(resources);
        try (var executor = Executors.newSingleThreadExecutor()) {
            var pending = executor.submit(() -> cache.exists(FILE));
            assertTrue(entered.await(2, TimeUnit.SECONDS));
            cache.clear();
            resume.countDown();
            assertTrue(pending.get(2, TimeUnit.SECONDS));
            assertEquals(0, cache.size());
        } finally { resume.countDown(); }
    }

    private static byte[] png(int color) throws IOException {
        BufferedImage image = new BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 2; y++) for (int x = 0; x < 2; x++) image.setRGB(x, y, color);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(image, "png", output);
        return output.toByteArray();
    }

    private static final class Resources implements IResourceManager {
        final Map<ResourceLocation, byte[]> files = new HashMap<>();
        AnimationMetadataSection animation;
        Runnable beforeRead = () -> {};
        int reads, closes;
        @Override public Set<String> getResourceDomains() { return Set.of("test"); }
        @Override public List<IResource> getAllResources(ResourceLocation location) throws IOException {
            return List.of(getResource(location));
        }
        @Override public IResource getResource(ResourceLocation location) throws IOException {
            reads++;
            beforeRead.run();
            byte[] data = files.get(location);
            if (data == null) throw new FileNotFoundException(location.toString());
            return new IResource() {
                @Override public ResourceLocation getResourceLocation() { return location; }
                @Override public InputStream getInputStream() { return new ByteArrayInputStream(data); }
                @Override public boolean hasMetadata() { return animation != null; }
                @Override @SuppressWarnings("unchecked") public <T extends IMetadataSection> T getMetadata(String name) {
                    return (T) animation;
                }
                @Override public String getResourcePackName() { return "test"; }
                @Override public void close() { closes++; }
            };
        }
    }
}
