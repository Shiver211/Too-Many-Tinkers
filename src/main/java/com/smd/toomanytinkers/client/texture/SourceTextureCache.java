package com.smd.toomanytinkers.client.texture;

import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.client.resources.data.AnimationMetadataSection;
import net.minecraft.client.resources.data.IMetadataSection;
import net.minecraft.util.ResourceLocation;

import java.io.ByteArrayInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.Map;

/** 仅供原生 PNG 加载路径使用；缓存压缩文件和动画元数据，不保留解码后的像素。 */
public final class SourceTextureCache {
    public static final long BUDGET = 4L * 1024 * 1024;
    private static final int MAX_ENTRIES = 8192;
    private final IResourceManager resources;
    private final long budget;
    private final Map<ResourceLocation, Source> sources = new LinkedHashMap<>(16, .75f, true);
    private long bytes;
    private int generation;

    public SourceTextureCache(IResourceManager resources) { this(resources, BUDGET); }

    SourceTextureCache(IResourceManager resources, long budget) {
        this.resources = resources;
        this.budget = budget;
    }

    public boolean exists(ResourceLocation file) {
        try { return source(file).data != null; }
        catch (IOException ignored) { return false; }
    }

    public IResource open(ResourceLocation file) throws IOException {
        Source source = source(file);
        if (source.data == null) throw new FileNotFoundException(file.toString());
        return new IResource() {
            private final InputStream input = new ByteArrayInputStream(source.data);
            @Override public ResourceLocation getResourceLocation() { return file; }
            @Override public InputStream getInputStream() { return input; }
            @Override public boolean hasMetadata() { return source.animation != null || source.metadataFailure != null; }
            @Override @SuppressWarnings("unchecked")
            public <T extends IMetadataSection> T getMetadata(String section) {
                // 此资源只交给 TextureAtlasSprite 的 PNG 加载器；自定义 loader 仍使用原资源管理器。
                if (!"animation".equals(section)) return null;
                if (source.metadataFailure != null) throw source.metadataFailure;
                return (T) source.animation;
            }
            @Override public String getResourcePackName() { return source.pack; }
            @Override public void close() throws IOException { input.close(); }
        };
    }

    private Source source(ResourceLocation file) throws IOException {
        int expected;
        synchronized (this) {
            Source cached = sources.get(file);
            if (cached != null) return cached;
            expected = generation;
        }
        Source loaded;
        try (IResource resource = resources.getResource(file)) {
            byte[] data = resource.getInputStream().readAllBytes();
            AnimationMetadataSection animation = null;
            RuntimeException failure = null;
            try { animation = resource.getMetadata("animation"); }
            catch (RuntimeException exception) { failure = exception; }
            loaded = new Source(data, animation, resource.getResourcePackName(), failure,
                    128L + file.toString().length() * 2L + data.length
                            + (animation == null ? 0 : 32L * animation.getFrameCount()));
        } catch (FileNotFoundException missing) {
            loaded = new Source(null, null, "", null, 96L + file.toString().length() * 2L);
        }
        synchronized (this) {
            if (expected != generation || loaded.weight > budget) return loaded;
            Source previous = sources.put(file, loaded);
            if (previous != null) bytes -= previous.weight;
            bytes += loaded.weight;
            var iterator = sources.values().iterator();
            while ((bytes > budget || sources.size() > MAX_ENTRIES) && iterator.hasNext()) {
                bytes -= iterator.next().weight;
                iterator.remove();
            }
        }
        return loaded;
    }

    public synchronized void clear() { generation++; sources.clear(); bytes = 0; }
    public synchronized long bytes() { return bytes; }
    public synchronized int size() { return sources.size(); }

    private record Source(byte[] data, AnimationMetadataSection animation, String pack,
                          RuntimeException metadataFailure, long weight) { }
}
