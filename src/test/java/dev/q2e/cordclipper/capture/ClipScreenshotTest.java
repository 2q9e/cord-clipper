package dev.q2e.cordclipper.capture;

import org.junit.jupiter.api.Test;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.fail;

class ClipScreenshotTest {
    @Test
    void discardsARequestAfterThePlayerOrWorldChanges() throws Exception {
        AtomicBoolean playingInOriginalWorld = new AtomicBoolean(true);
        var discarded = ClipScreenshot.request(playingInOriginalWorld::get);
        playingInOriginalWorld.set(false);

        ClipScreenshot.afterRender(result -> fail("The replacement framebuffer must not be read"));
        assertNull(discarded.get(1, TimeUnit.SECONDS));

        var accepted = ClipScreenshot.request(() -> true);
        byte[] png = {1, 2, 3};
        ClipScreenshot.afterRender(result -> result.complete(png));
        assertArrayEquals(png, accepted.get(1, TimeUnit.SECONDS));
    }
}
