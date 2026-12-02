package dev.q2e.cordclipper;

import com.mojang.blaze3d.platform.InputConstants;
import dev.q2e.cordclipper.capture.ClientStateReader;
import dev.q2e.cordclipper.capture.ClipScreenshot;
import dev.q2e.cordclipper.config.CordClipperConfig;
import dev.q2e.cordclipper.config.WebhookEndpoint;
import dev.q2e.cordclipper.model.CoordinateSnapshot;
import dev.q2e.cordclipper.screen.CordClipperScreen;
import dev.q2e.cordclipper.webhook.DiscordWebhookSender;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

public final class CordClipperClient implements ClientModInitializer {
    private static final Logger LOGGER = LoggerFactory.getLogger("cord_clipper");
    private static final int LEGACY_UNKNOWN_KEY_CODE = InputConstants.UNKNOWN.getValue();
    private static final KeyMapping.Category KEY_CATEGORY =
            KeyMapping.Category.register(Identifier.fromNamespaceAndPath("cord_clipper", "main"));

    private static CordClipperConfig config;
    private static KeyMapping openScreenKey;
    private static boolean clipKeyWasDown;

    @Override
    public void onInitializeClient() {
        config = CordClipperConfig.load();
        openScreenKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.cord_clipper.open",
                InputConstants.Type.KEYSYM,
                InputConstants.KEY_O,
                KEY_CATEGORY
        ));

        ClientTickEvents.END_CLIENT_TICK.register(CordClipperClient::onClientTick);
        LOGGER.info("Cord Clipper initialized.");
    }

    private static void onClientTick(Minecraft client) {
        try {
            while (openScreenKey.consumeClick()) {
                if (client.player != null && !(client.gui.screen() instanceof CordClipperScreen)) {
                    client.gui.setScreen(new CordClipperScreen(
                            client.gui.screen(),
                            config,
                            () -> clipCurrentCoordinates(client)
                    ));
                }
            }

            int clipKeyCode = config.getClipKeyCode();
            InputConstants.Key clipKey = clipKeyCode == LEGACY_UNKNOWN_KEY_CODE
                    ? InputConstants.UNKNOWN
                    : InputConstants.Type.KEYSYM.getOrCreate(clipKeyCode);
            boolean clipKeyDown = clipKeyCode != LEGACY_UNKNOWN_KEY_CODE
                    && clipKeyCode != InputConstants.KEY_F3
                    && InputConstants.isKeyDown(client.getWindow(), clipKey.getValue());
            if (clipKeyDown && !clipKeyWasDown
                    && client.gui.screen() == null
                    && client.player != null) {
                clipCurrentCoordinates(client);
            }
            clipKeyWasDown = clipKeyDown;
        } catch (RuntimeException exception) {
            // Clipping and input handling never surface an error in the game UI.
            LOGGER.warn("Could not process Cord Clipper input.");
        }
    }

    private static void clipCurrentCoordinates(Minecraft client) {
        try {
            List<WebhookEndpoint> destinations = config.getWebhooks();
            if (destinations.isEmpty()) {
                return;
            }

            CoordinateSnapshot coordinates = ClientStateReader.capture(client).orElse(null);
            if (coordinates == null) {
                return;
            }
            if (!config.shouldAttachScreenshot()) {
                DiscordWebhookSender.sendAll(destinations, coordinates);
                return;
            }

            var world = client.level;
            var player = client.player;
            // Wait for a gameplay frame so the settings form never appears in the image.
            if (client.gui.screen() instanceof CordClipperScreen) {
                client.gui.setScreen(null);
            }
            ClipScreenshot.request(() -> client.level == world && client.player == player)
                    .thenAccept(png -> DiscordWebhookSender.sendAll(destinations, coordinates, png));
        } catch (RuntimeException exception) {
            // Keep diagnostics out of the game UI and never log payloads or webhook URLs.
            LOGGER.warn("Could not capture or submit clipped coordinates.");
        }
    }

    public static void capturePendingScreenshot() {
        ClipScreenshot.afterRender(result -> {
            Minecraft client = Minecraft.getInstance();
            if (client.player == null || client.gui.screen() != null || client.gui.overlay() != null) {
                result.complete(null);
                return;
            }
            Screenshot.takeScreenshot(client.gameRenderer.mainRenderTarget(), image ->
                    ClipScreenshot.encode(result, image, image.getWidth(), image.getHeight(), image::getPixel));
        });
    }
}
