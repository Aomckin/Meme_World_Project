package world.lab;

import java.io.IOException;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

final class ThumbnailDispatch implements AutoCloseable {
    enum Result { PUBLISHED, DUPLICATE }

    interface Renderer {
        String render(String sourceKey) throws IOException;
    }

    private final Renderer renderer;
    private final ConcurrentHashMap<String, String> published = new ConcurrentHashMap<>();
    private final ThreadPoolExecutor workers = new ThreadPoolExecutor(
        2, 2, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(1), new ThreadPoolExecutor.AbortPolicy());

    ThumbnailDispatch(Renderer renderer) {
        this.renderer = renderer;
    }

    CompletableFuture<Result> submit(String sourceKey) {
        return CompletableFuture.supplyAsync(() -> consume(sourceKey), workers);
    }

    private Result consume(String sourceKey) {
        if (published.containsKey(sourceKey)) return Result.DUPLICATE;
        for (int attempt = 1; ; attempt++) {
            try {
                String output = renderer.render(sourceKey);
                // 两份消息可能都完成计算；只有先发布的结果可见，后到者不能覆盖。
                return published.putIfAbsent(sourceKey, output) == null ? Result.PUBLISHED : Result.DUPLICATE;
            } catch (IOException failure) {
                if (attempt == 3) throw new CompletionException(failure);
            }
        }
    }

    String thumbnail(String sourceKey) {
        return published.get(sourceKey);
    }

    @Override public void close() {
        workers.close();
    }
}
