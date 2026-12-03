package dev.q2e.cordclipper.config;

import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Client-only settings persisted under {@code .minecraft/config}.
 *
 * Webhook URLs are stored so the user only has to enter them once. Callers
 * should display only endpoint labels and must never log URLs.
 */
public final class CordClipperConfig {
    private static final Logger LOGGER = LoggerFactory.getLogger("cord_clipper");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final String FILE_NAME = "cord-clipper.json";
    // Keep the integer key-code format written by 0.1.0 configs. Minecraft 26.x
    // uses SDL key codes, so target adapters translate at the game boundary.
    private static final int KEY_UNKNOWN = -1;
    private static final int KEY_SPACE = 32;
    private static final int KEY_G = 71;
    private static final int KEY_F3 = 292;
    private static final int KEY_LAST = 348;

    private final Path configPath;
    private final List<WebhookEndpoint> webhooks = new ArrayList<>();
    private int clipKeyCode = KEY_G;
    private boolean attachScreenshot;
    private boolean needsRewrite;

    private CordClipperConfig(Path configPath) {
        this.configPath = configPath;
    }

    public static CordClipperConfig load() {
        return load(FabricLoader.getInstance().getConfigDir().resolve(FILE_NAME));
    }

    static CordClipperConfig load(Path configPath) {
        CordClipperConfig config = new CordClipperConfig(configPath);

        if (!Files.isRegularFile(configPath)) {
            return config;
        }

        try (BufferedReader reader = Files.newBufferedReader(configPath)) {
            StoredConfig stored = GSON.fromJson(reader, StoredConfig.class);
            if (stored == null) {
                config.needsRewrite = true;
                return config;
            }

            if (isValidKeyCode(stored.clipKeyCode)) {
                config.clipKeyCode = stored.clipKeyCode;
            } else {
                config.needsRewrite = true;
            }
            config.attachScreenshot = stored.attachScreenshot;

            if (stored.webhooks != null) {
                for (StoredWebhook entry : stored.webhooks) {
                    if (entry == null || entry.url == null || entry.url.isBlank()) {
                        config.needsRewrite = true;
                        continue;
                    }

                    String id = entry.id == null || entry.id.isBlank()
                            ? UUID.randomUUID().toString()
                            : entry.id;
                    String label = entry.label == null || entry.label.isBlank()
                            ? "Webhook " + (config.webhooks.size() + 1)
                            : entry.label;

                    try {
                        String url = entry.url.trim();
                        if (DiscordWebhookUrl.requestUri(url) == null) {
                            config.needsRewrite = true;
                            continue;
                        }
                        config.webhooks.add(new WebhookEndpoint(id, label, url));
                    } catch (RuntimeException ignored) {
                        // Skip an invalid entry without exposing its secret URL.
                        config.needsRewrite = true;
                    }
                }
            } else {
                config.needsRewrite = true;
            }
        } catch (IOException | RuntimeException ignored) {
            LOGGER.warn("Could not read Cord Clipper settings. Defaults will be used.");
        }

        return config;
    }

    public synchronized List<WebhookEndpoint> getWebhooks() {
        return List.copyOf(webhooks);
    }

    /**
     * Adds a destination and saves it immediately. The caller should clear
     * its text field after calling this method and should never render the URL
     * again.
     */
    public synchronized void addWebhook(String label, String url) {
        String trimmedUrl = url == null ? null : url.trim();
        if (DiscordWebhookUrl.requestUri(trimmedUrl) == null) {
            return;
        }

        String safeLabel = label == null || label.isBlank()
                ? "Webhook " + (webhooks.size() + 1)
                : label.trim();
        List<WebhookEndpoint> replacement = new ArrayList<>(webhooks);
        replacement.add(new WebhookEndpoint(UUID.randomUUID().toString(), safeLabel, trimmedUrl));
        replaceSettings(replacement, clipKeyCode, attachScreenshot);
    }

    public synchronized boolean removeWebhook(String id) {
        if (id == null || id.isBlank()) {
            return false;
        }

        List<WebhookEndpoint> replacement = new ArrayList<>(webhooks);
        return replacement.removeIf(endpoint -> endpoint.id().equals(id))
                && replaceSettings(replacement, clipKeyCode, attachScreenshot);
    }

    public synchronized int getClipKeyCode() {
        return clipKeyCode;
    }

    public synchronized boolean shouldAttachScreenshot() {
        return attachScreenshot;
    }

    public synchronized void setClipKeyCode(int keyCode) {
        if (!isValidKeyCode(keyCode)) {
            return;
        }

        replaceSettings(webhooks, keyCode, attachScreenshot);
    }

    /** Applies the staged settings only after writing them successfully. */
    public synchronized boolean replaceSettings(List<WebhookEndpoint> replacementWebhooks, int replacementKeyCode,
                                                boolean replacementAttachScreenshot) {
        if (replacementWebhooks == null) {
            return false;
        }

        List<WebhookEndpoint> safeWebhooks = new ArrayList<>(replacementWebhooks.size());
        for (WebhookEndpoint endpoint : replacementWebhooks) {
            if (endpoint != null) {
                safeWebhooks.add(endpoint);
            }
        }
        int safeKeyCode = isValidKeyCode(replacementKeyCode) ? replacementKeyCode : clipKeyCode;
        if (webhooks.equals(safeWebhooks) && clipKeyCode == safeKeyCode
                && attachScreenshot == replacementAttachScreenshot && !needsRewrite) {
            return true;
        }
        if (!save(safeWebhooks, safeKeyCode, replacementAttachScreenshot)) {
            return false;
        }

        webhooks.clear();
        webhooks.addAll(safeWebhooks);
        clipKeyCode = safeKeyCode;
        attachScreenshot = replacementAttachScreenshot;
        needsRewrite = false;
        return true;
    }

    private boolean save(List<WebhookEndpoint> replacementWebhooks, int replacementKeyCode,
                         boolean replacementAttachScreenshot) {
        Path parent = configPath.getParent();
        Path temporaryPath = null;
        StoredConfig stored = new StoredConfig();
        stored.clipKeyCode = replacementKeyCode;
        stored.attachScreenshot = replacementAttachScreenshot;
        stored.webhooks = new ArrayList<>(replacementWebhooks.size());
        for (WebhookEndpoint endpoint : replacementWebhooks) {
            StoredWebhook entry = new StoredWebhook();
            entry.id = endpoint.id();
            entry.label = endpoint.label();
            entry.url = endpoint.url();
            stored.webhooks.add(entry);
        }

        try {
            if (parent != null) {
                Files.createDirectories(parent);
            }

            temporaryPath = createTemporaryConfigFile(parent);
            try (BufferedWriter writer = Files.newBufferedWriter(temporaryPath)) {
                GSON.toJson(stored, writer);
            }

            try {
                Files.move(temporaryPath, configPath,
                        StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temporaryPath, configPath, StandardCopyOption.REPLACE_EXISTING);
            }
            return true;
        } catch (IOException | RuntimeException ignored) {
            if (temporaryPath != null) {
                try {
                    Files.deleteIfExists(temporaryPath);
                } catch (IOException | RuntimeException cleanupIgnored) {
                    // Report the original save failure below.
                }
            }
            LOGGER.warn("Could not save Cord Clipper settings.");
            return false;
        }
    }

    private static Path createTemporaryConfigFile(Path parent) throws IOException {
        if (parent == null) {
            throw new IOException("Cord Clipper settings path has no parent directory");
        }

        try {
            return Files.createTempFile(parent, FILE_NAME + ".", ".tmp",
                    PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        } catch (UnsupportedOperationException ignored) {
            return Files.createTempFile(parent, FILE_NAME + ".", ".tmp");
        }
    }

    private static boolean isValidKeyCode(int keyCode) {
        return keyCode == KEY_UNKNOWN
                || (keyCode >= KEY_SPACE
                && keyCode <= KEY_LAST
                && keyCode != KEY_F3);
    }

    private static final class StoredConfig {
        private int clipKeyCode = KEY_G;
        private boolean attachScreenshot;
        private List<StoredWebhook> webhooks = new ArrayList<>();
    }

    private static final class StoredWebhook {
        private String id;
        private String label;
        private String url;
    }
}
