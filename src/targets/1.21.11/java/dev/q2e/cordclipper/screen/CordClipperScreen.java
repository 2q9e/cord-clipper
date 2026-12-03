package dev.q2e.cordclipper.screen;

import dev.q2e.cordclipper.config.CordClipperConfig;
import dev.q2e.cordclipper.config.DiscordWebhookUrl;
import dev.q2e.cordclipper.config.WebhookEndpoint;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.input.KeyInput;
import net.minecraft.client.util.InputUtil;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Compact settings panel for webhook destinations and the clip key.
 *
 * <p>Webhook URLs are accepted in the text box and retained only in memory
 * until Save is selected. They are never included in labels, previews, or
 * other rendered text.</p>
 */
public final class CordClipperScreen extends Screen {
    private static final int ROW_HEIGHT = 22;
    private static final int ROW_CONTENT_HEIGHT = 20;
    private static final int REMOVE_BUTTON_WIDTH = 66;
    private static final int RENAME_BUTTON_WIDTH = 56;
    private static final int WEBHOOK_LABEL_MAX_LENGTH = 48;

    private final Screen parent;
    private final CordClipperConfig config;
    private final Runnable clipAction;
    private final List<WebhookEndpoint> stagedWebhooks = new ArrayList<>();

    private int stagedClipKeyCode;
    private boolean stagedAttachScreenshot;
    private int firstVisibleWebhook;
    private boolean listeningForClipKey;
    private Text settingsError;
    private String editingWebhookId;

    private int panelX;
    private int panelY;
    private int panelWidth;
    private int panelHeight;
    private int listTop;
    private int listBottom;
    private int visibleRows;

    private TextFieldWidget webhookLabelField;
    private TextFieldWidget webhookUrlField;
    private ButtonWidget clipKeyButton;
    private ButtonWidget webhookActionButton;

    public CordClipperScreen(Screen parent, CordClipperConfig config, Runnable clipAction) {
        super(Text.translatable("screen.cord_clipper.title"));
        this.parent = parent;
        this.config = config;
        this.clipAction = clipAction;
        this.stagedWebhooks.addAll(config.getWebhooks());
        this.stagedClipKeyCode = config.getClipKeyCode();
        this.stagedAttachScreenshot = config.shouldAttachScreenshot();
    }

    @Override
    protected void init() {
        clearChildren();

        panelWidth = Math.min(460, Math.max(300, width - 24));
        panelHeight = Math.min(360, Math.max(220, height - 24));
        panelX = (width - panelWidth) / 2;
        panelY = (height - panelHeight) / 2;

        int contentX = panelX + 14;
        int contentWidth = panelWidth - 28;

        int screenshotControlWidth = (contentWidth - 8) / 2;
        addDrawableChild(ButtonWidget.builder(
                Text.translatable("screen.cord_clipper.clip_now"),
                button -> clipNow()
        ).dimensions(contentX, panelY + 38, contentWidth - screenshotControlWidth - 8, 20).build());
        addDrawableChild(ButtonWidget.builder(
                screenshotMessage(),
                button -> {
                    stagedAttachScreenshot = !stagedAttachScreenshot;
                    button.setMessage(screenshotMessage());
                }
        ).dimensions(contentX + contentWidth - screenshotControlWidth, panelY + 38, screenshotControlWidth, 20).build());

        clipKeyButton = addDrawableChild(ButtonWidget.builder(
                clipKeyMessage(),
                button -> {
                    listeningForClipKey = true;
                    clipKeyButton.setMessage(Text.literal("Press a key…"));
                }
        ).dimensions(contentX, panelY + 64, contentWidth, 20).build());

        webhookLabelField = new TextFieldWidget(
                textRenderer,
                contentX,
                panelY + 88,
                contentWidth,
                20,
                Text.translatable("screen.cord_clipper.label_hint")
        );
        webhookLabelField.setMaxLength(WEBHOOK_LABEL_MAX_LENGTH);
        webhookLabelField.setPlaceholder(Text.translatable("screen.cord_clipper.label_hint"));
        if (editingWebhookId != null) {
            WebhookEndpoint endpoint = findWebhook(editingWebhookId);
            if (endpoint != null) {
                webhookLabelField.setText(endpoint.label());
            }
        }
        addDrawableChild(webhookLabelField);

        int addButtonWidth = 78;
        int fieldWidth = contentWidth - addButtonWidth - 8;
        webhookUrlField = new TextFieldWidget(
                textRenderer,
                contentX,
                panelY + 112,
                fieldWidth,
                20,
                Text.literal("Paste Discord webhook URL")
        );
        webhookUrlField.setMaxLength(512);
        webhookUrlField.setPlaceholder(Text.literal("Paste Discord webhook URL"));
        addDrawableChild(webhookUrlField);

        webhookActionButton = addDrawableChild(ButtonWidget.builder(
                webhookActionMessage(),
                button -> addWebhook()
        ).dimensions(contentX + fieldWidth + 8, panelY + 112, addButtonWidth, 20).build());

        listTop = panelY + 153;
        int bottomButtonY = panelY + panelHeight - 32;
        listBottom = bottomButtonY - 9;
        visibleRows = Math.max(0, (listBottom - listTop) / ROW_HEIGHT);
        clampScrollOffset();

        int gap = 8;
        int buttonWidth = (contentWidth - gap) / 2;
        addDrawableChild(ButtonWidget.builder(
                Text.translatable("screen.cord_clipper.save"),
                button -> {
                    if (persistStagedSettings()) {
                        closeToParent();
                    }
                }
        ).dimensions(contentX, bottomButtonY, buttonWidth, 20).build());

        addDrawableChild(ButtonWidget.builder(
                Text.translatable("screen.cord_clipper.cancel"),
                button -> closeToParent()
        ).dimensions(contentX + buttonWidth + gap, bottomButtonY, buttonWidth, 20).build());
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

        String url = webhookUrlField.getText().trim();
        if (DiscordWebhookUrl.requestUri(url) == null) {
            settingsError = Text.translatable("screen.cord_clipper.invalid_webhook_url");
            return;
        }
        settingsError = null;
        String label = webhookLabelField.getText().trim();
        stagedWebhooks.add(new WebhookEndpoint(UUID.randomUUID().toString(),
                label.isEmpty() ? nextWebhookLabel() : label, url));
        firstVisibleWebhook = Math.max(0, stagedWebhooks.size() - visibleRows);

        webhookLabelField.setText("");
        // Do not leave a saved webhook URL on screen after it is added.
        webhookUrlField.setText("");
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

    private Text webhookActionMessage() {
        return Text.translatable(editingWebhookId == null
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
            webhookLabelField.setText("");
        } else {
            if (editingWebhookId != null) {
                applyWebhookLabelEdit();
            }
            WebhookEndpoint endpoint = findWebhook(id);
            if (endpoint == null) {
                return;
            }
            editingWebhookId = id;
            webhookLabelField.setText(endpoint.label());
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
                String label = webhookLabelField.getText().trim();
                if (label.isEmpty()) {
                    label = nextWebhookLabel(id);
                }
                stagedWebhooks.set(index, new WebhookEndpoint(endpoint.id(), label, endpoint.url()));
                break;
            }
        }
        editingWebhookId = null;
        webhookLabelField.setText("");
        refreshWebhookActionMessage();
    }

    private boolean persistStagedSettings() {
        applyWebhookLabelEdit();
        boolean saved = config.replaceSettings(stagedWebhooks, stagedClipKeyCode, stagedAttachScreenshot);
        settingsError = saved ? null : Text.translatable("screen.cord_clipper.save_failed");
        return saved;
    }

    private void closeToParent() {
        if (client != null) {
            client.setScreen(parent);
        }
    }

    @Override
    public void close() {
        closeToParent();
    }

    private Text screenshotMessage() {
        return Text.translatable(stagedAttachScreenshot
                ? "screen.cord_clipper.screenshot_on"
                : "screen.cord_clipper.screenshot_off");
    }

    private Text clipKeyMessage() {
        if (listeningForClipKey) {
            return Text.literal("Press a key…");
        }
        if (stagedClipKeyCode == GLFW.GLFW_KEY_UNKNOWN) {
            return Text.translatable("screen.cord_clipper.clip_key", "Unbound");
        }
        return Text.translatable("screen.cord_clipper.clip_key", keyName(stagedClipKeyCode));
    }

    private static String keyName(int keyCode) {
        return InputUtil.Type.KEYSYM.createFromCode(keyCode).getLocalizedText().getString();
    }

    @Override
    public boolean keyPressed(KeyInput input) {
        if (listeningForClipKey) {
            listeningForClipKey = false;
            int keyCode = input.key();
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
                stagedClipKeyCode = GLFW.GLFW_KEY_UNKNOWN;
            } else if (keyCode != GLFW.GLFW_KEY_F3 && keyCode != GLFW.GLFW_KEY_UNKNOWN) {
                stagedClipKeyCode = keyCode;
            }
            if (clipKeyButton != null) {
                clipKeyButton.setMessage(clipKeyMessage());
            }
            return true;
        }
        return super.keyPressed(input);
    }

    @Override
    public boolean mouseClicked(Click click, boolean doubled) {
        double mouseX = click.x();
        double mouseY = click.y();
        int removeX = panelX + panelWidth - 82;
        int renameX = removeX - 4 - RENAME_BUTTON_WIDTH;
        if (click.button() == GLFW.GLFW_MOUSE_BUTTON_1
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
        if (click.button() == GLFW.GLFW_MOUSE_BUTTON_1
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
                    webhookLabelField.setText("");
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
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        context.fill(0, 0, width, height, 0x80000000);

        context.fill(panelX, panelY, panelX + panelWidth, panelY + panelHeight, 0xD01C1510);
        drawBorder(context, panelX, panelY, panelWidth, panelHeight, 0xFF000000);

        context.drawCenteredTextWithShadow(
                textRenderer,
                Text.translatable("screen.cord_clipper.title"),
                width / 2,
                panelY + 15,
                0xFFFFFFFF
        );

        if (settingsError != null) {
            context.drawTextWithShadow(textRenderer, settingsError, panelX + 14, panelY + 140, 0xFFFFA096);
        } else {
            Text webhookHeading = Text.translatable("screen.cord_clipper.webhooks");
            context.drawTextWithShadow(textRenderer, webhookHeading, panelX + 14, panelY + 140, 0xFFE0D5C9);
            context.drawTextWithShadow(
                    textRenderer,
                    Text.literal("(" + stagedWebhooks.size() + ")"),
                    panelX + 14 + textRenderer.getWidth(webhookHeading) + 5,
                    panelY + 140,
                    0xFFAAA092
            );
        }

        renderWebhookRows(context, mouseX, mouseY);
        super.render(context, mouseX, mouseY, delta);
    }

    private void renderWebhookRows(DrawContext context, int mouseX, int mouseY) {
        if (stagedWebhooks.isEmpty()) {
            context.drawTextWithShadow(
                    textRenderer,
                    Text.literal("No webhooks configured"),
                    panelX + 18,
                    listTop + 5,
                    0xFFAAA092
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
            context.drawTextWithShadow(
                    textRenderer,
                    Text.literal(truncateWebhookLabel(label, renameX - panelX - 28)),
                    panelX + 20,
                    y + 6,
                    0xFFFFFFFF
            );

            context.fill(renameX, y + 1, renameX + RENAME_BUTTON_WIDTH, y + ROW_CONTENT_HEIGHT - 1, 0x70402016);
            drawBorder(context, renameX, y + 1, RENAME_BUTTON_WIDTH, ROW_CONTENT_HEIGHT - 2, 0xFF000000);
            String editKey = stagedWebhooks.get(endpointIndex).id().equals(editingWebhookId)
                    ? "screen.cord_clipper.editing"
                    : "screen.cord_clipper.rename";
            context.drawCenteredTextWithShadow(textRenderer, Text.translatable(editKey),
                    renameX + RENAME_BUTTON_WIDTH / 2, y + 6, 0xFFFFFFFF);

            context.fill(removeX, y + 1, removeX + REMOVE_BUTTON_WIDTH, y + ROW_CONTENT_HEIGHT - 1, 0x7020100D);
            drawBorder(context, removeX, y + 1, REMOVE_BUTTON_WIDTH, ROW_CONTENT_HEIGHT - 2, 0xFF000000);
            context.drawCenteredTextWithShadow(
                    textRenderer,
                    Text.translatable("screen.cord_clipper.remove"),
                    removeX + REMOVE_BUTTON_WIDTH / 2,
                    y + 6,
                    0xFFFFD8D0
            );
        }
    }

    private String truncateWebhookLabel(String label, int maxWidth) {
        if (textRenderer.getWidth(label) <= maxWidth) {
            return label;
        }

        String ellipsis = "…";
        int low = 0;
        int high = label.codePointCount(0, label.length());
        while (low < high) {
            int middle = (low + high + 1) / 2;
            int end = label.offsetByCodePoints(0, middle);
            if (textRenderer.getWidth(label.substring(0, end) + ellipsis) <= maxWidth) {
                low = middle;
            } else {
                high = middle - 1;
            }
        }
        if (textRenderer.getWidth(ellipsis) > maxWidth) {
            return "";
        }
        return label.substring(0, label.offsetByCodePoints(0, low)) + ellipsis;
    }

    @Override
    public boolean shouldPause() {
        return false;
    }

    private static void drawBorder(DrawContext context, int x, int y, int width, int height, int color) {
        context.fill(x, y, x + width, y + 1, color);
        context.fill(x, y + height - 1, x + width, y + height, color);
        context.fill(x, y + 1, x + 1, y + height - 1, color);
        context.fill(x + width - 1, y + 1, x + width, y + height - 1, color);
    }
}
