package net.gta5phone;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

/**
 * Los Santos Customs in-garage customization screen.
 * Appears ONLY after the drive-in animation completes.
 * Reuses the exact same 64 PantoPaint colors (slot 0 / slot 1) and 16 PantoEmblem emblems (0..15)
 * as the pre-race preparation menu, updating the real 3D car inside the garage live.
 */
public class GarageTuningScreen extends Screen {
    private static final int HEADER_BG = 0xEE1D202E;
    private static final int PANEL_BG = 0xE61E1F30;
    private static final int ACCENT = 0xFFFFBB53;
    private static final int ACCENT_BRIGHT = 0xFFFFD07B;
    private static final int ACCENT_DARK = 0xFF8C5D18;
    private static final int TEXT_WHITE = 0xFFFFFFFF;
    private static final int TEXT_MUTED = 0xFFCBD5E1;

    private int draftPrimary;
    private int draftSecondary;
    private int draftEmblem;
    private boolean actionSent = false;

    // Layout hitboxes
    private int panelX, panelY, panelW, panelH;
    private int rowH = 18;
    private int pPrevX, pPrevY, pNextX, pNextY;
    private int sPrevX, sPrevY, sNextX, sNextY;
    private int ePrevX, ePrevY, eNextX, eNextY;
    private int arrowW = 16;
    private int saveX, saveY, saveW, saveH;
    private int cancelX, cancelY, cancelW, cancelH;

    public GarageTuningScreen(int primary, int secondary, int emblem) {
        super(Text.literal("Los Santos Customs"));
        this.draftPrimary = Math.floorMod(primary, RaceTrackManager.CAR_COLORS.length);
        this.draftSecondary = Math.floorMod(secondary, RaceTrackManager.CAR_COLORS.length);
        this.draftEmblem = Math.floorMod(emblem, RaceTrackManager.EMBLEM_NAMES.length);
    }

    @Override
    protected void init() {
        super.init();
        computeLayout();
    }

    private void computeLayout() {
        panelW = Math.min(182, Math.max(156, this.width / 3));
        panelX = 14;
        panelY = 18;

        int y = panelY + 34;
        pPrevX = panelX + 8;
        pPrevY = y;
        pNextX = panelX + panelW - 8 - arrowW;
        pNextY = y;

        y += rowH + 14;
        sPrevX = panelX + 8;
        sPrevY = y;
        sNextX = panelX + panelW - 8 - arrowW;
        sNextY = y;

        y += rowH + 14;
        ePrevX = panelX + 8;
        ePrevY = y;
        eNextX = panelX + panelW - 8 - arrowW;
        eNextY = y;

        y += rowH + 14;
        saveX = panelX + 8;
        saveY = y;
        saveW = panelW - 16;
        saveH = 22;

        cancelX = panelX + 8;
        cancelY = saveY + saveH + 6;
        cancelW = panelW - 16;
        cancelH = 18;

        panelH = (cancelY + cancelH + 10) - panelY;
    }

    @Override
    public boolean shouldPause() {
        return false;
    }

    @Override
    public void renderBackground(DrawContext context, int mouseX, int mouseY, float delta) {
        // Keep live 3D garage world crisp and completely unobstructed
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        MinecraftClient client = this.client != null ? this.client : MinecraftClient.getInstance();
        if (client == null || client.textRenderer == null) {
            return;
        }
        computeLayout();

        // Subtle panel shadow & GTA 5 LSC dark-graphite / amber-gold card
        context.fill(panelX + 2, panelY + 3, panelX + panelW + 2, panelY + panelH + 3, 0x66000000);
        context.fill(panelX, panelY, panelX + panelW, panelY + panelH, PANEL_BG);

        // Header bar
        int headerH = 22;
        context.fill(panelX, panelY, panelX + panelW, panelY + headerH, HEADER_BG);
        context.fill(panelX, panelY + headerH - 2, panelX + panelW, panelY + headerH, ACCENT);
        drawScaled(context, "LOS SANTOS CUSTOMS", panelX + 9, panelY + 7, 0.72f, ACCENT_BRIGHT, true);

        // Row 1: Primary color (slot 0)
        drawColorRow(context, "Основной цвет", draftPrimary, pPrevX, pPrevY, pNextX, pNextY, mouseX, mouseY);
        // Row 2: Secondary color (slot 1)
        drawColorRow(context, "Доп. цвет", draftSecondary, sPrevX, sPrevY, sNextX, sNextY, mouseX, mouseY);
        // Row 3: Emblem (0..15)
        drawEmblemRow(context, "Эмблема банды", draftEmblem, ePrevX, ePrevY, eNextX, eNextY, mouseX, mouseY);

        // Save button
        boolean hovSave = isInside(mouseX, mouseY, saveX, saveY, saveW, saveH);
        context.fill(saveX, saveY, saveX + saveW, saveY + saveH, hovSave ? ACCENT_BRIGHT : ACCENT);
        context.fill(saveX, saveY, saveX + saveW, saveY + 1, 0x88FFFFFF);
        drawCentered(context, "Сохранить", saveX + saveW / 2.0f, saveY + 7.0f, 0.80f, 0xFF1A140A, false);

        // Cancel button (exit without overwriting saved customization)
        boolean hovCancel = isInside(mouseX, mouseY, cancelX, cancelY, cancelW, cancelH);
        context.fill(cancelX, cancelY, cancelX + cancelW, cancelY + cancelH, hovCancel ? 0xFF34394E : 0xCC222638);
        context.fill(cancelX, cancelY + cancelH - 1, cancelX + cancelW, cancelY + cancelH, 0x44FFFFFF);
        drawCentered(context, "Выйти (Esc)", cancelX + cancelW / 2.0f, cancelY + 5.5f, 0.68f, TEXT_MUTED, false);
    }

    private void drawColorRow(DrawContext context, String label, int colorIndex,
                              int prevX, int prevY, int nextX, int nextY, int mouseX, int mouseY) {
        drawScaled(context, label, prevX, prevY - 10, 0.60f, TEXT_MUTED, false);

        boolean hovP = isInside(mouseX, mouseY, prevX, prevY, arrowW, rowH);
        boolean hovN = isInside(mouseX, mouseY, nextX, nextY, arrowW, rowH);

        context.fill(prevX, prevY, prevX + arrowW, prevY + rowH, hovP ? ACCENT_DARK : 0xFF161926);
        drawCentered(context, "‹", prevX + arrowW / 2.0f, prevY + 4.5f, 0.85f, TEXT_WHITE, false);

        context.fill(nextX, nextY, nextX + arrowW, nextY + rowH, hovN ? ACCENT_DARK : 0xFF161926);
        drawCentered(context, "›", nextX + arrowW / 2.0f, nextY + 4.5f, 0.85f, TEXT_WHITE, false);

        int midX0 = prevX + arrowW + 3;
        int midX1 = nextX - 3;
        context.fill(midX0, prevY, midX1, prevY + rowH, 0xFF141724);

        int safeIdx = Math.floorMod(colorIndex, RaceTrackManager.CAR_COLORS.length);
        int rgb = RaceTrackManager.CAR_COLORS[safeIdx].rgb();
        String name = RaceTrackManager.CAR_COLORS[safeIdx].name();

        int swX = midX0 + 4;
        int swY = prevY + 4;
        context.fill(swX - 1, swY - 1, swX + 11, swY + 11, 0x88FFFFFF);
        context.fill(swX, swY, swX + 10, swY + 10, 0xFF000000 | rgb);

        String labelText = safeIdx + 1 + ". " + name;
        int maxW = Math.max(20, midX1 - (swX + 15) - 3);
        PhoneRenderer.drawFittedLeftText(context, this.textRenderer, labelText,
                swX + 14, prevY + 6.0f, maxW, 0.58f, TEXT_WHITE, false);
    }

    private void drawEmblemRow(DrawContext context, String label, int emblemId,
                               int prevX, int prevY, int nextX, int nextY, int mouseX, int mouseY) {
        drawScaled(context, label, prevX, prevY - 10, 0.60f, TEXT_MUTED, false);

        boolean hovP = isInside(mouseX, mouseY, prevX, prevY, arrowW, rowH);
        boolean hovN = isInside(mouseX, mouseY, nextX, nextY, arrowW, rowH);

        context.fill(prevX, prevY, prevX + arrowW, prevY + rowH, hovP ? ACCENT_DARK : 0xFF161926);
        drawCentered(context, "‹", prevX + arrowW / 2.0f, prevY + 4.5f, 0.85f, TEXT_WHITE, false);

        context.fill(nextX, nextY, nextX + arrowW, nextY + rowH, hovN ? ACCENT_DARK : 0xFF161926);
        drawCentered(context, "›", nextX + arrowW / 2.0f, nextY + 4.5f, 0.85f, TEXT_WHITE, false);

        int midX0 = prevX + arrowW + 3;
        int midX1 = nextX - 3;
        context.fill(midX0, prevY, midX1, prevY + rowH, 0xFF141724);

        int safeE = Math.floorMod(emblemId, RaceTrackManager.EMBLEM_NAMES.length);
        String eName = RaceTrackManager.EMBLEM_NAMES[safeE];

        if (safeE > 0) {
            int badgeRgb = RaceTrackManager.EMBLEM_COLORS[Math.min(safeE, RaceTrackManager.EMBLEM_COLORS.length - 1)];
            context.fill(midX0 + 4, prevY + 4, midX0 + 14, prevY + 14, 0x88FFFFFF);
            context.fill(midX0 + 5, prevY + 5, midX0 + 13, prevY + 13, 0xFF000000 | badgeRgb);
        } else {
            context.fill(midX0 + 4, prevY + 4, midX0 + 14, prevY + 14, 0x44FFFFFF);
        }
        int maxW = Math.max(20, midX1 - (midX0 + 18) - 3);
        PhoneRenderer.drawFittedLeftText(context, this.textRenderer, eName,
                midX0 + 18, prevY + 6.0f, maxW, 0.58f, safeE > 0 ? TEXT_WHITE : 0xFF94A3B8, false);
    }

    private void applyLivePreview() {
        GarageClientController.sendPreview(draftPrimary, draftSecondary, draftEmblem);
        PhoneSounds.play(PhoneSounds.PHONE_NAV, 1.05f, 0.6f);
    }

    private void saveAndExit() {
        if (actionSent) {
            return;
        }
        actionSent = true;
        PhoneSounds.play(PhoneSounds.PHONE_SELECT, 1.18f, 0.78f);
        GarageClientController.sendSaveAndExit(draftPrimary, draftSecondary, draftEmblem);
    }

    private void cancelAndExit() {
        if (actionSent) {
            return;
        }
        actionSent = true;
        PhoneSounds.play(PhoneSounds.PHONE_BACK, 1.0f, 0.65f);
        GarageClientController.sendCancelExit();
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button != GLFW.GLFW_MOUSE_BUTTON_LEFT || actionSent) {
            return super.mouseClicked(mouseX, mouseY, button);
        }
        if (isInside(mouseX, mouseY, pPrevX, pPrevY, arrowW, rowH)) {
            draftPrimary = Math.floorMod(draftPrimary - 1, RaceTrackManager.CAR_COLORS.length);
            applyLivePreview();
            return true;
        }
        if (isInside(mouseX, mouseY, pNextX, pNextY, arrowW, rowH)) {
            draftPrimary = Math.floorMod(draftPrimary + 1, RaceTrackManager.CAR_COLORS.length);
            applyLivePreview();
            return true;
        }
        if (isInside(mouseX, mouseY, sPrevX, sPrevY, arrowW, rowH)) {
            draftSecondary = Math.floorMod(draftSecondary - 1, RaceTrackManager.CAR_COLORS.length);
            applyLivePreview();
            return true;
        }
        if (isInside(mouseX, mouseY, sNextX, sNextY, arrowW, rowH)) {
            draftSecondary = Math.floorMod(draftSecondary + 1, RaceTrackManager.CAR_COLORS.length);
            applyLivePreview();
            return true;
        }
        if (isInside(mouseX, mouseY, ePrevX, ePrevY, arrowW, rowH)) {
            draftEmblem = Math.floorMod(draftEmblem - 1, RaceTrackManager.EMBLEM_NAMES.length);
            applyLivePreview();
            return true;
        }
        if (isInside(mouseX, mouseY, eNextX, eNextY, arrowW, rowH)) {
            draftEmblem = Math.floorMod(draftEmblem + 1, RaceTrackManager.EMBLEM_NAMES.length);
            applyLivePreview();
            return true;
        }
        if (isInside(mouseX, mouseY, saveX, saveY, saveW, saveH)) {
            saveAndExit();
            return true;
        }
        if (isInside(mouseX, mouseY, cancelX, cancelY, cancelW, cancelH)) {
            cancelAndExit();
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            cancelAndExit();
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) {
            saveAndExit();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public void close() {
        if (!actionSent) {
            cancelAndExit();
        }
        super.close();
    }

    private static boolean isInside(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx <= x + w && my >= y && my <= y + h;
    }

    private void drawScaled(DrawContext context, String text, float x, float y, float scale, int color, boolean shadow) {
        MatrixStack m = context.getMatrices();
        m.push();
        m.translate(x, y, 0.0f);
        m.scale(scale, scale, 1.0f);
        context.drawText(this.textRenderer, text, 0, 0, color, shadow);
        m.pop();
    }

    private void drawCentered(DrawContext context, String text, float cx, float y, float scale, int color, boolean shadow) {
        MatrixStack m = context.getMatrices();
        m.push();
        m.translate(cx, y, 0.0f);
        m.scale(scale, scale, 1.0f);
        int tw = this.textRenderer.getWidth(text);
        context.drawText(this.textRenderer, text, -tw / 2, 0, color, shadow);
        m.pop();
    }
}
