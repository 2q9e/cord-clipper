package dev.q2e.cordclipper.screen;

import com.mojang.blaze3d.platform.InputConstants;
import dev.q2e.cordclipper.config.CordClipperConfig;
import dev.q2e.cordclipper.config.DiscordWebhookUrl;
import dev.q2e.cordclipper.config.WebhookEndpoint;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Compact settings panel for webhook destinations and the clip key.
 * Webhook URLs are never shown after they have been added.
 */
public final class CordClipperScreen extends Screen {
    private static final int ROW_HEIGHT = 22;
    private static final int ROW_CONTENT_HEIGHT = 20;
    private static final int REMOVE_BUTTON_WIDTH = 66;
    private static final int RENAME_BUTTON_WIDTH = 56;
    private static final int WEBHOOK_LABEL_MAX_LENGTH = 48;
    private static final int UNKNOWN_KEY_CODE = InputConstants.UNKNOWN.getValue();

    private final Screen parent;
    private final CordClipperConfig config;
    private final Runnable clipAction;
    private final List<WebhookEndpoint> stagedWebhooks = new ArrayList<>();

    private int stagedClipKeyCode;
    private boolean stagedAttachScreenshot;
    private int firstVisibleWebhook;
    private boolean listeningForClipKey;
    private Component settingsError;
    private String editingWebhookId;

    private int panelX;
    private int panelY;
    private int panelWidth;
    private int panelHeight;
    private int listTop;
    private int listBottom;
    private int visibleRows;

    private EditBox webhookLabelField;
    private EditBox webhookUrlField;
    private Button clipKeyButton;
    private Button webhookActionButton;

    public CordClipperScreen(Screen parent, CordClipperConfig config, Runnable clipAction) {
        super(Component.translatable("screen.cord_clipper.title"));
        this.parent = parent;
        this.config = config;
        this.clipAction = clipAction;
        this.stagedWebhooks.addAll(config.getWebhooks());
        this.stagedClipKeyCode = config.getClipKeyCode();
        this.stagedAttachScreenshot = config.shouldAttachScreenshot();
    }

    @Override
    protected void init() {
        clearWidgets();

        panelWidth = Math.min(460, Math.max(300, width - 24));
        panelHeight = Math.min(360, Math.max(220, height - 24));
        panelX = (width - panelWidth) / 2;
        panelY = (height - panelHeight) / 2;

        int contentX = panelX + 14;
        int contentWidth = panelWidth - 28;

        int screenshotControlWidth = (contentWidth - 8) / 2;
        addRenderableWidget(Button.builder(
                Component.translatable("screen.cord_clipper.clip_now"),
                button -> clipNow()
        ).bounds(contentX, panelY + 38, contentWidth - screenshotControlWidth - 8, 20).build());
        addRenderableWidget(Button.builder(
                screenshotMessage(),
                button -> {
                    stagedAttachScreenshot = !stagedAttachScreenshot;
                    button.setMessage(screenshotMessage());
                }
        ).bounds(contentX + contentWidth - screenshotControlWidth, panelY + 38, screenshotControlWidth, 20).build());

        clipKeyButton = addRenderableWidget(Button.builder(
                clipKeyMessage(),
                button -> {
                    listeningForClipKey = true;
                    clipKeyButton.setMessage(Component.literal("Press a key…"));
                }
        ).bounds(contentX, panelY + 64, contentWidth, 20).build());

        webhookLabelField = new EditBox(
                font,
                contentX,
                panelY + 88,
                contentWidth,
                20,
                Component.translatable("screen.cord_clipper.label_hint")
        );
        webhookLabelField.setMaxLength(WEBHOOK_LABEL_MAX_LENGTH);
        webhookLabelField.setHint(Component.translatable("screen.cord_clipper.label_hint"));
        if (editingWebhookId != null) {
            WebhookEndpoint endpoint = findWebhook(editingWebhookId);
            if (endpoint != null) {
                webhookLabelField.setValue(endpoint.label());
            }
        }
        addRenderableWidget(webhookLabelField);

        int addButtonWidth = 78;
        int fieldWidth = contentWidth - addButtonWidth - 8;
        webhookUrlField = new EditBox(
                font,
                contentX,
                panelY + 112,
                fieldWidth,
                20,
                Component.literal("Paste Discord webhook URL")
        );
        webhookUrlField.setMaxLength(512);
        webhookUrlField.setHint(Component.translatable("screen.cord_clipper.url_hint"));
        addRenderableWidget(webhookUrlField);

        webhookActionButton = addRenderableWidget(Button.builder(
                webhookActionMessage(),
                button -> addWebhook()
        ).bounds(contentX + fieldWidth + 8, panelY + 112, addButtonWidth, 20).build());

        listTop = panelY + 153;
        int bottomButtonY = panelY + panelHeight - 32;
        listBottom = bottomButtonY - 9;
        visibleRows = Math.max(0, (listBottom - listTop) / ROW_HEIGHT);
        clampScrollOffset();

        int gap = 8;
        int buttonWidth = (contentWidth - gap) / 2;
        addRenderableWidget(Button.builder(
                Component.translatable("screen.cord_clipper.save"),
                button -> {
                    if (persistStagedSettings()) {
                        closeToParent();
                    }
                }
        ).bounds(contentX, bottomButtonY, buttonWidth, 20).build());

        addRenderableWidget(Button.builder(
                Component.translatable("screen.cord_clipper.cancel"),
                button -> closeToParent()
        ).bounds(contentX + buttonWidth + gap, bottomButtonY, buttonWidth, 20).build());
    }

    private void clipNow() {
        if (persistStagedSettings() && clipAction != null) {
            clipAction.run();
        }
    }

    private void addWebhook() {
        if (editingWebhookId != null) {
            applyWebhookLabelEdit();
            settingsError = null;
            return;
        }

        String url = webhookUrlField.getValue().trim();
        if (DiscordWebhookUrl.requestUri(url) == null) {
            settingsError = Component.translatable("screen.cord_clipper.invalid_webhook_url");
            return;
        }
        settingsError = null;
        String label = webhookLabelField.getValue().trim();
        stagedWebhooks.add(new WebhookEndpoint(UUID.randomUUID().toString(),
                label.isEmpty() ? nextWebhookLabel() : label, url));
        firstVisibleWebhook = Math.max(0, stagedWebhooks.size() - visibleRows);

        webhookLabelField.setValue("");
        // Clear the secret immediately so it is no longer visible in the field.
        webhookUrlField.setValue("");
    }

    private String nextWebhookLabel() {
        return nextWebhookLabel(null);
    }

    private String nextWebhookLabel(String excludedId) {
        Set<String> labels = new HashSet<>();
        for (WebhookEndpoint endpoint : stagedWebhooks) {
            if (!endpoint.id().equals(excludedId)) {
                labels.add(endpoint.label());
            }
        }

        int number = 1;
        while (labels.contains("Webhook " + number)) {
            number++;
        }
        return "Webhook " + number;
    }

    private Component webhookActionMessage() {
        return Component.translatable(editingWebhookId == null
                ? "screen.cord_clipper.add_webhook"
                : "screen.cord_clipper.set_label");
    }

    private void refreshWebhookActionMessage() {
        if (webhookActionButton != null) {
            webhookActionButton.setMessage(webhookActionMessage());
        }
    }

    private WebhookEndpoint findWebhook(String id) {
        for (WebhookEndpoint endpoint : stagedWebhooks) {
            if (endpoint.id().equals(id)) {
                return endpoint;
            }
        }
        return null;
    }

    private void toggleWebhookLabelEdit(String id) {
        if (id.equals(editingWebhookId)) {
            editingWebhookId = null;
            webhookLabelField.setValue("");
        } else {
            if (editingWebhookId != null) {
                applyWebhookLabelEdit();
            }
            WebhookEndpoint endpoint = findWebhook(id);
            if (endpoint == null) {
                return;
            }
            editingWebhookId = id;
            webhookLabelField.setValue(endpoint.label());
        }
        settingsError = null;
        refreshWebhookActionMessage();
    }

    private void applyWebhookLabelEdit() {
        if (editingWebhookId == null) {
            return;
        }

        String id = editingWebhookId;
        for (int index = 0; index < stagedWebhooks.size(); index++) {
            WebhookEndpoint endpoint = stagedWebhooks.get(index);
            if (endpoint.id().equals(id)) {
                String label = webhookLabelField.getValue().trim();
                if (label.isEmpty()) {
                    label = nextWebhookLabel(id);
                }
                stagedWebhooks.set(index, new WebhookEndpoint(endpoint.id(), label, endpoint.url()));
                break;
            }
        }
        editingWebhookId = null;
        webhookLabelField.setValue("");
        refreshWebhookActionMessage();
    }

    private boolean persistStagedSettings() {
        applyWebhookLabelEdit();
        boolean saved = config.replaceSettings(stagedWebhooks, stagedClipKeyCode, stagedAttachScreenshot);
        settingsError = saved ? null : Component.translatable("screen.cord_clipper.save_failed");
        return saved;
    }

    private void closeToParent() {
        if (minecraft != null) {
            minecraft.setScreen(parent);
        }
    }

    @Override
    public void onClose() {
        closeToParent();
    }

    private Component screenshotMessage() {
        return Component.translatable(stagedAttachScreenshot
                ? "screen.cord_clipper.screenshot_on"
                : "screen.cord_clipper.screenshot_off");
    }

    private Component clipKeyMessage() {
        if (listeningForClipKey) {
            return Component.translatable("screen.cord_clipper.set_key");
        }
        if (stagedClipKeyCode == UNKNOWN_KEY_CODE) {
            return Component.translatable("screen.cord_clipper.clip_key", "Unbound");
        }
        return Component.translatable("screen.cord_clipper.clip_key", keyName(stagedClipKeyCode));
    }

    private static String keyName(int keyCode) {
        return fromLegacyKeyCode(keyCode).getDisplayName().getString();
    }

    private static InputConstants.Key fromLegacyKeyCode(int keyCode) {
        return InputConstants.Type.KEYSYM.getOrCreate(keyCode);
    }

    @Override
    public boolean keyPressed(KeyEvent input) {
        if (listeningForClipKey) {
            listeningForClipKey = false;
            int keyCode = input.key();
            if (keyCode == InputConstants.KEY_ESCAPE) {
                stagedClipKeyCode = UNKNOWN_KEY_CODE;
            } else if (keyCode != InputConstants.KEY_F3 && keyCode != UNKNOWN_KEY_CODE) {
                InputConstants.Key selectedKey = fromLegacyKeyCode(keyCode);
                if (selectedKey.getType() == InputConstants.Type.KEYSYM) {
                    stagedClipKeyCode = selectedKey.getValue();
                }
            }
            if (clipKeyButton != null) {
                clipKeyButton.setMessage(clipKeyMessage());
            }
            return true;
        }
        return super.keyPressed(input);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent click, boolean doubled) {
        double mouseX = click.x();
        double mouseY = click.y();
        int removeX = panelX + panelWidth - 82;
        int renameX = removeX - 4 - RENAME_BUTTON_WIDTH;
        if (click.button() == InputConstants.MOUSE_BUTTON_LEFT
                && mouseX >= renameX && mouseX < renameX + RENAME_BUTTON_WIDTH
                && mouseY >= listTop && mouseY < listBottom) {
            int visibleIndex = (int) ((mouseY - listTop) / ROW_HEIGHT);
            int endpointIndex = firstVisibleWebhook + visibleIndex;
            int rowY = listTop + visibleIndex * ROW_HEIGHT;
            if (visibleIndex < visibleRows && endpointIndex < stagedWebhooks.size()
                    && mouseY >= rowY + 1 && mouseY < rowY + ROW_CONTENT_HEIGHT - 1) {
                toggleWebhookLabelEdit(stagedWebhooks.get(endpointIndex).id());
                return true;
            }
        }
        if (click.button() == 0
                && mouseX >= removeX && mouseX < removeX + REMOVE_BUTTON_WIDTH
                && mouseY >= listTop && mouseY < listBottom) {
            int visibleIndex = (int) ((mouseY - listTop) / ROW_HEIGHT);
            int endpointIndex = firstVisibleWebhook + visibleIndex;
            int rowY = listTop + visibleIndex * ROW_HEIGHT;
            if (visibleIndex < visibleRows && endpointIndex < stagedWebhooks.size()
                    && mouseY >= rowY + 1 && mouseY < rowY + ROW_CONTENT_HEIGHT - 1) {
                WebhookEndpoint removed = stagedWebhooks.remove(endpointIndex);
                if (removed.id().equals(editingWebhookId)) {
                    editingWebhookId = null;
                    webhookLabelField.setValue("");
                    refreshWebhookActionMessage();
                }
                clampScrollOffset();
                return true;
            }
        }
        return super.mouseClicked(click, doubled);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        if (mouseX >= panelX && mouseX <= panelX + panelWidth
                && mouseY >= listTop && mouseY < listBottom
                && stagedWebhooks.size() > visibleRows) {
            firstVisibleWebhook -= (int) Math.signum(verticalAmount);
            clampScrollOffset();
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount);
    }

    private void clampScrollOffset() {
        int max = Math.max(0, stagedWebhooks.size() - visibleRows);
        firstVisibleWebhook = Math.max(0, Math.min(firstVisibleWebhook, max));
    }

    @Override
    public void render(GuiGraphics context, int mouseX, int mouseY, float delta) {
        context.fill(0, 0, width, height, 0x80000000);
        context.fill(panelX, panelY, panelX + panelWidth, panelY + panelHeight, 0xD01C1510);
        drawBorder(context, panelX, panelY, panelWidth, panelHeight, 0xFF000000);

        Component title = Component.translatable("screen.cord_clipper.title");
        context.drawString(font, title, width / 2 - font.width(title) / 2, panelY + 15, 0xFFFFFFFF, true);

        if (settingsError != null) {
            context.drawString(font, settingsError, panelX + 14, panelY + 140, 0xFFFFA096, true);
        } else {
            Component webhookHeading = Component.translatable("screen.cord_clipper.webhooks");
            context.drawString(font, webhookHeading, panelX + 14, panelY + 140, 0xFFE0D5C9, true);
            context.drawString(
                    font,
                    Component.literal("(" + stagedWebhooks.size() + ")"),
                    panelX + 14 + font.width(webhookHeading) + 5,
                    panelY + 140,
                    0xFFAAA092,
                    true
            );
        }

        renderWebhookRows(context, mouseX, mouseY);
        super.render(context, mouseX, mouseY, delta);
    }

    private void renderWebhookRows(GuiGraphics context, int mouseX, int mouseY) {
        if (stagedWebhooks.isEmpty()) {
            context.drawString(
                    font,
                    Component.literal("No webhooks configured"),
                    panelX + 18,
                    listTop + 5,
                    0xFFAAA092,
                    true
            );
            return;
        }

        for (int row = 0; row < visibleRows; row++) {
            int endpointIndex = firstVisibleWebhook + row;
            if (endpointIndex >= stagedWebhooks.size()) {
                break;
            }

            int y = listTop + row * ROW_HEIGHT;
            boolean hovered = mouseX >= panelX + 12 && mouseX <= panelX + panelWidth - 12
                    && mouseY >= y && mouseY < y + ROW_CONTENT_HEIGHT;
            int rowColor = hovered ? 0xA03B2B20 : 0x80291F19;
            context.fill(panelX + 12, y, panelX + panelWidth - 12, y + ROW_CONTENT_HEIGHT, rowColor);
            drawBorder(context, panelX + 12, y, panelWidth - 24, ROW_CONTENT_HEIGHT, 0xFF000000);

            int removeX = panelX + panelWidth - 82;
            int renameX = removeX - 4 - RENAME_BUTTON_WIDTH;
            String label = stagedWebhooks.get(endpointIndex).label();
            context.drawString(
                    font,
                    Component.literal(truncateWebhookLabel(label, renameX - panelX - 28)),
                    panelX + 20,
                    y + 6,
                    0xFFFFFFFF,
                    true
            );

            context.fill(renameX, y + 1, renameX + RENAME_BUTTON_WIDTH, y + ROW_CONTENT_HEIGHT - 1, 0x70402016);
            drawBorder(context, renameX, y + 1, RENAME_BUTTON_WIDTH, ROW_CONTENT_HEIGHT - 2, 0xFF000000);
            String editKey = stagedWebhooks.get(endpointIndex).id().equals(editingWebhookId)
                    ? "screen.cord_clipper.editing"
                    : "screen.cord_clipper.rename";
            context.drawCenteredString(font, Component.translatable(editKey),
                    renameX + RENAME_BUTTON_WIDTH / 2, y + 6, 0xFFFFFFFF);

            context.fill(removeX, y + 1, removeX + REMOVE_BUTTON_WIDTH, y + ROW_CONTENT_HEIGHT - 1, 0x7020100D);
            drawBorder(context, removeX, y + 1, REMOVE_BUTTON_WIDTH, ROW_CONTENT_HEIGHT - 2, 0xFF000000);
            context.drawCenteredString(
                    font,
                    Component.translatable("screen.cord_clipper.remove"),
                    removeX + REMOVE_BUTTON_WIDTH / 2,
                    y + 6,
                    0xFFFFD8D0
            );
        }
    }

    private String truncateWebhookLabel(String label, int maxWidth) {
        if (font.width(label) <= maxWidth) {
            return label;
        }

        String ellipsis = "…";
        int low = 0;
        int high = label.codePointCount(0, label.length());
        while (low < high) {
            int middle = (low + high + 1) / 2;
            int end = label.offsetByCodePoints(0, middle);
            if (font.width(label.substring(0, end) + ellipsis) <= maxWidth) {
                low = middle;
            } else {
                high = middle - 1;
            }
        }
        if (font.width(ellipsis) > maxWidth) {
            return "";
        }
        return label.substring(0, label.offsetByCodePoints(0, low)) + ellipsis;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private static void drawBorder(GuiGraphics context, int x, int y, int width, int height, int color) {
        context.fill(x, y, x + width, y + 1, color);
        context.fill(x, y + height - 1, x + width, y + height, color);
        context.fill(x, y + 1, x + 1, y + height - 1, color);
        context.fill(x + width - 1, y + 1, x + width, y + height - 1, color);
    }
}
