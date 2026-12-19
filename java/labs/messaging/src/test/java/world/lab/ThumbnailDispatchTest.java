package world.lab;

import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.*;
import static world.lab.ThumbnailDispatch.Result.*;

class ThumbnailDispatchTest {
    @Test void concurrentDeliveriesMayRenderTwiceButPublishOnlyOnce() {
        var renders = new AtomicInteger();
        var rendering = new CompletableFuture<Void>();
        var finishSlow = new CompletableFuture<Void>();
        try (var dispatch = new ThumbnailDispatch(key -> {
            if (renders.incrementAndGet() == 1) {
                rendering.complete(null);
                finishSlow.orTimeout(5, SECONDS).join();
                return "slow";
            }
            return "fast";
        })) {
            var slow = dispatch.submit("asset-1");
            rendering.orTimeout(5, SECONDS).join();
            try {
                assertEquals(PUBLISHED, dispatch.submit("asset-1").orTimeout(5, SECONDS).join());
            } finally {
                finishSlow.complete(null);
            }
            assertEquals(DUPLICATE, slow.join());
            assertEquals(DUPLICATE, dispatch.submit("asset-1").join());
            assertEquals("fast", dispatch.thumbnail("asset-1"));
            assertEquals(2, renders.get());
        }
    }

    @Test void transientIoFailureSucceedsOnThirdAttempt() {
        var attempts = new AtomicInteger();
        try (var dispatch = new ThumbnailDispatch(key -> {
            if (attempts.incrementAndGet() < 3) throw new IOException("busy");
            return "thumb-ok";
        })) {
            assertEquals(PUBLISHED, dispatch.submit("asset-2").join());
            assertEquals(3, attempts.get());
            assertEquals("thumb-ok", dispatch.thumbnail("asset-2"));
        }
    }

    @Test void exhaustedRetriesExposeFailureAndAllowRedelivery() {
        var attempts = new AtomicInteger();
        try (var dispatch = new ThumbnailDispatch(key -> {
            if (attempts.incrementAndGet() <= 3) throw new IOException("offline");
            return "recovered";
        })) {
            var failed = dispatch.submit("asset-3");
            var error = assertThrows(CompletionException.class, failed::join);
            assertInstanceOf(IOException.class, error.getCause());
            assertEquals(3, attempts.get());
            assertNull(dispatch.thumbnail("asset-3"));
            assertEquals(PUBLISHED, dispatch.submit("asset-3").join());
            assertEquals("recovered", dispatch.thumbnail("asset-3"));
        }
    }

    @Test void invalidInputIsNotRetried() {
        var attempts = new AtomicInteger();
        try (var dispatch = new ThumbnailDispatch(key -> {
            attempts.incrementAndGet();
            throw new IllegalArgumentException("invalid image");
        })) {
            var failed = dispatch.submit("asset-4");
            var error = assertThrows(CompletionException.class, failed::join);
            assertInstanceOf(IllegalArgumentException.class, error.getCause());
            assertEquals(1, attempts.get());
        }
    }

    @Test void fullPoolRejectsSynchronouslyWithoutLosingAcceptedWork() {
        var release = new CompletableFuture<Void>();
        try (var dispatch = new ThumbnailDispatch(key -> {
            release.orTimeout(5, SECONDS).join();
            return "thumb-" + key;
        })) {
            var first = dispatch.submit("a");
            var second = dispatch.submit("b");
            var queued = dispatch.submit("c");
            try {
                assertThrows(RejectedExecutionException.class, () -> dispatch.submit("d"));
            } finally {
                release.complete(null);
            }
            assertEquals(PUBLISHED, first.join());
            assertEquals(PUBLISHED, second.join());
            assertEquals(PUBLISHED, queued.join());
            assertNull(dispatch.thumbnail("d"));
            assertEquals(PUBLISHED, dispatch.submit("d").join());
        }
    }
}
