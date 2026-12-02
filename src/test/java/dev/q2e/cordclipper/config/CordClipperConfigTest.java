package dev.q2e.cordclipper.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CordClipperConfigTest {
    @TempDir
    Path temp;

    @Test
    void appliesSettingsOnlyAfterTheyCanBeSaved() throws Exception {
        Path configPath = temp.resolve("cord-clipper.json");
        Files.createDirectory(configPath);
        CordClipperConfig config = CordClipperConfig.load(configPath);
        int originalKey = config.getClipKeyCode();
        List<WebhookEndpoint> webhooks = List.of(
                new WebhookEndpoint("id", "Webhook 1", "https://discord.com/api/webhooks/123/token"));

        assertFalse(config.replaceSettings(webhooks, 72, true));
        assertEquals(List.of(), config.getWebhooks());
        assertEquals(originalKey, config.getClipKeyCode());
        assertFalse(config.shouldAttachScreenshot());

        Files.delete(configPath);
        assertTrue(config.replaceSettings(webhooks, 72, true));

        CordClipperConfig reloaded = CordClipperConfig.load(configPath);
        assertEquals(webhooks, reloaded.getWebhooks());
        assertEquals(72, reloaded.getClipKeyCode());
        assertTrue(reloaded.shouldAttachScreenshot());
    }

    @Test
    void leavesUnreadableSettingsOnDiskWhenNothingChanged() throws Exception {
        Path configPath = temp.resolve("cord-clipper.json");
        String damagedSettings = "{\"webhooks\":[";
        Files.writeString(configPath, damagedSettings);

        CordClipperConfig config = CordClipperConfig.load(configPath);
        assertTrue(config.replaceSettings(config.getWebhooks(), config.getClipKeyCode(),
                config.shouldAttachScreenshot()));
        assertEquals(damagedSettings, Files.readString(configPath));
    }
}
