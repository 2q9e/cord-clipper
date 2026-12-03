package dev.q2e.cordclipper.capture;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntBinaryOperator;

/** Queues framebuffer captures one at a time and encodes them off the render thread. */
public final class ClipScreenshot {
    private static final Logger LOGGER = LoggerFactory.getLogger("cord_clipper");
    private static final int MAX_EDGE = 1600;
    private static final long CAPTURE_TIMEOUT_SECONDS = 5;
    private static final Object CAPTURE_LOCK = new Object();
    private static final Deque<Capture> CAPTURES = new ArrayDeque<>();

    private ClipScreenshot() {
    }

    public static CompletableFuture<byte[]> request(BooleanSupplier sameWorldAndPlayer) {
        Capture capture = new Capture(new CompletableFuture<>(), new AtomicBoolean(), sameWorldAndPlayer);
        CompletableFuture<byte[]> completion = capture.result
                .completeOnTimeout(null, CAPTURE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .whenComplete((png, failure) -> remove(capture));
        synchronized (CAPTURE_LOCK) {
            if (!capture.result.isDone()) {
                CAPTURES.addLast(capture);
            }
        }
        return completion;
    }

    public static void afterRender(Consumer<CompletableFuture<byte[]>> readFramebuffer) {
        Capture capture;
        synchronized (CAPTURE_LOCK) {
            while (!CAPTURES.isEmpty() && CAPTURES.peekFirst().result.isDone()) {
                CAPTURES.removeFirst();
            }
            capture = CAPTURES.peekFirst();
            if (capture == null || !capture.started.compareAndSet(false, true)) {
                return;
            }
        }

        try {
            if (capture.sameWorldAndPlayer.getAsBoolean()) {
                readFramebuffer.accept(capture.result);
            } else {
                capture.result.complete(null);
            }
        } catch (RuntimeException ignored) {
            LOGGER.warn("Could not capture the Minecraft framebuffer for a Cord Clipper screenshot.");
            capture.result.complete(null);
        }
    }

    private static void remove(Capture capture) {
        synchronized (CAPTURE_LOCK) {
            CAPTURES.remove(capture);
        }
    }

    /** Takes ownership of the screenshot image, even if the request already expired. */
    public static void encode(CompletableFuture<byte[]> result, AutoCloseable image,
                              int width, int height, IntBinaryOperator argbAt) {
        CompletableFuture.runAsync(() -> {
            byte[] png = null;
            try (image) {
                if (!result.isDone()) {
                    png = encodePng(width, height, argbAt);
                }
            } catch (Exception ignored) {
                LOGGER.warn("Could not encode the Cord Clipper screenshot.");
            }
            result.complete(png);
        });
    }

    private static byte[] encodePng(int width, int height, IntBinaryOperator argbAt) throws IOException {
        double scale = Math.min(1.0, (double) MAX_EDGE / Math.max(width, height));
        int outputWidth = Math.max(1, (int) Math.round(width * scale));
        int outputHeight = Math.max(1, (int) Math.round(height * scale));
        BufferedImage output = new BufferedImage(outputWidth, outputHeight, BufferedImage.TYPE_INT_RGB);
        int[] pixels = ((DataBufferInt) output.getRaster().getDataBuffer()).getData();

        for (int y = 0; y < outputHeight; y++) {
            int sourceY = y * height / outputHeight;
            for (int x = 0; x < outputWidth; x++) {
                int sourceX = x * width / outputWidth;
                pixels[y * outputWidth + x] = argbAt.applyAsInt(sourceX, sourceY);
            }
        }

        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (MemoryCacheImageOutputStream stream = new MemoryCacheImageOutputStream(bytes)) {
            if (!ImageIO.write(output, "png", stream)) {
                throw new IOException("PNG writer unavailable");
            }
        }
        return bytes.toByteArray();
    }

    private record Capture(CompletableFuture<byte[]> result, AtomicBoolean started,
                           BooleanSupplier sameWorldAndPlayer) {
    }
}
