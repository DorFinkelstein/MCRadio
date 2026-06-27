package com.dorfinkelstein.mcradio.client.gui;

import com.dorfinkelstein.mcradio.audio.CustomAudioPlayer;
import com.dorfinkelstein.mcradio.music.MusicEntry;
import com.dorfinkelstein.mcradio.music.RadioMusicManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.glfw.GLFWDropCallback;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

@OnlyIn(Dist.CLIENT)
public class RadioScreen extends Screen {

    // Layout constants
    private static final int GUI_W = 360;
    private static final int GUI_H_MAX = 270;
    private static final int GUI_H_MIN = 140;
    private static final int HEADER_H = 24;
    private static final int FOOTER_H = 32;
    private static final int ROW_H = 20;
    private static final int PADDING = 6;

    // Colors
    private static final int COL_BG = 0xE0101018;
    private static final int COL_PANEL = 0xFF1A1A28;
    private static final int COL_BORDER = 0xFF3A3A5A;
    private static final int COL_ROW_EVEN = 0xFF161622;
    private static final int COL_ROW_ODD = 0xFF1E1E2E;
    private static final int COL_ROW_HOVER = 0xFF252538;
    private static final int COL_ROW_PLAYING = 0xFF1A2A1A;
    private static final int COL_ACCENT = 0xFF5A8FFF;
    private static final int COL_ACCENT_DIM = 0xFF3A5FAA;
    private static final int COL_TEXT = 0xFFDDDDFF;
    private static final int COL_TEXT_DIM = 0xFF888899;
    private static final int COL_GREEN = 0xFF55DD55;
    private static final int COL_RED = 0xFFDD5555;
    private static final int COL_ORANGE = 0xFFFFAA33;
    private static final int COL_CHECK_ON = 0xFF44BB44;
    private static final int COL_CHECK_OFF = 0xFF555566;

    private int guiX, guiY, guiH;
    private int listX, listY, listW, listH;
    private int scrollOffset = 0;
    private int hoveredRow = -1;

    private Button stopButton;

    // The callback that was installed before we opened (from another mod or vanilla); restored on close
    private GLFWDropCallback previousDropCallback = null;

    // Rename state
    private EditBox renameBox;
    private MusicEntry renamingEntry = null;

    // Drop feedback
    private String dropMessage = null;
    private long dropMessageExpiry = 0;

    public RadioScreen() {
        super(Component.literal("MCRadio"));
    }

    @Override
    protected void init() {
        // Fit panel to screen: shrink height if needed, keep top visible
        guiH = Math.max(GUI_H_MIN, Math.min(GUI_H_MAX, height - 8));
        guiX = (width - GUI_W) / 2;
        guiY = Math.max(4, (height - guiH) / 2);

        listX = guiX + PADDING;
        listY = guiY + HEADER_H + PADDING;
        listW = GUI_W - PADDING * 2;
        listH = guiH - HEADER_H - FOOTER_H - PADDING;

        int footerY = guiY + guiH - FOOTER_H + 6;

        stopButton = Button.builder(Component.literal("■ Stop"), b -> RadioMusicManager.INSTANCE.stopAll())
                .bounds(guiX + PADDING, footerY, 60, 20)
                .build();
        addRenderableWidget(stopButton);

        renameBox = new EditBox(font, guiX + PADDING, listY, listW - 60, 18, Component.literal(""));
        renameBox.setVisible(false);
        renameBox.setMaxLength(64);
        addRenderableWidget(renameBox);

        setupDropCallback();
    }

    private void setupDropCallback() {
        long window = Minecraft.getInstance().getWindow().getWindow();
        // Save the previous callback so we can restore it when the screen closes
        previousDropCallback = GLFW.glfwSetDropCallback(window, (win, count, names) -> {
            List<File> accepted = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                String path = GLFWDropCallback.getName(names, i);
                String lower = path.toLowerCase(java.util.Locale.ROOT);
                if (lower.endsWith(".mp3") || lower.endsWith(".wav")) {
                    accepted.add(new File(path));
                }
            }
            if (!accepted.isEmpty()) {
                for (File f : accepted) RadioMusicManager.INSTANCE.addCustomFile(f);
                dropMessage = "Added " + accepted.size() + " track(s)";
            } else {
                dropMessage = "Only MP3/WAV files supported";
            }
            dropMessageExpiry = System.currentTimeMillis() + 3000;
        });
    }

    @Override
    public void onClose() {
        long window = Minecraft.getInstance().getWindow().getWindow();
        // Restore whatever callback was there before we opened (could be another mod's)
        GLFWDropCallback ourCallback = GLFW.glfwSetDropCallback(window, previousDropCallback);
        if (ourCallback != null) ourCallback.free();
        previousDropCallback = null;
        cancelRename();
        RadioMusicManager.INSTANCE.save();
        super.onClose();
    }

    @Override
    public boolean isPauseScreen() { return false; }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        // Dim background
        g.fill(0, 0, width, height, 0x88000000);

        // Main panel
        drawPanel(g, guiX, guiY, GUI_W, guiH);

        // Header
        g.fill(guiX, guiY, guiX + GUI_W, guiY + HEADER_H, COL_PANEL);
        drawBorderBottom(g, guiX, guiY + HEADER_H - 1, GUI_W);
        g.drawCenteredString(font, "MCRadio", guiX + GUI_W / 2, guiY + 7, COL_ACCENT);

        // Footer separator
        int footerTop = guiY + guiH - FOOTER_H;
        drawBorderTop(g, guiX, footerTop, GUI_W);
        g.fill(guiX, footerTop, guiX + GUI_W, guiY + guiH, COL_PANEL);

        // Drop hint / drop message / audio error
        String audioErr = CustomAudioPlayer.INSTANCE.lastError;
        String hint;
        int hintColor;
        if (audioErr != null) {
            // Truncate long errors so they fit
            String display = font.width(audioErr) > GUI_W - 16
                    ? font.plainSubstrByWidth(audioErr, GUI_W - 24) + "..."
                    : audioErr;
            hint = "Error: " + display;
            hintColor = COL_RED;
        } else if (dropMessage != null && System.currentTimeMillis() < dropMessageExpiry) {
            hint = dropMessage;
            hintColor = COL_GREEN;
        } else {
            hint = "Drop MP3 / WAV files here to add tracks";
            hintColor = COL_TEXT_DIM;
        }
        g.drawCenteredString(font, hint, guiX + GUI_W / 2, guiY + guiH - 13, hintColor);

        // Track list
        renderTrackList(g, mouseX, mouseY);

        // Rename overlay
        if (renamingEntry != null) {
            renameBox.render(g, mouseX, mouseY, partialTick);
        }

        // Widgets (stop button, volume slider)
        super.render(g, mouseX, mouseY, partialTick);
    }

    private void renderTrackList(GuiGraphics g, int mouseX, int mouseY) {
        List<MusicEntry> entries = RadioMusicManager.INSTANCE.getEntries();
        int visibleRows = listH / ROW_H;

        // Clamp scroll
        int maxScroll = Math.max(0, entries.size() - visibleRows);
        scrollOffset = Math.min(scrollOffset, maxScroll);

        // Section headers
        boolean hasCustom = entries.stream().anyMatch(MusicEntry::isCustom);
        boolean hasVanilla = entries.stream().anyMatch(e -> !e.isCustom());

        int y = listY;
        boolean inCustomSection = false;
        hoveredRow = -1;

        for (int i = scrollOffset; i < entries.size() && y < listY + listH; i++) {
            MusicEntry entry = entries.get(i);

            // Section divider
            if (entry.isCustom() && hasVanilla && !inCustomSection) {
                inCustomSection = true;
                if (y + 12 <= listY + listH) {
                    g.fill(listX, y, listX + listW, y + 12, COL_BG);
                    g.drawString(font, "--- Custom Tracks ---", listX + 4, y + 2, COL_TEXT_DIM);
                    y += 12;
                    if (y >= listY + listH) break;
                }
            }

            boolean isPlaying = isEntryPlaying(entry);
            boolean hovered = mouseX >= listX && mouseX < listX + listW
                    && mouseY >= y && mouseY < y + ROW_H;
            if (hovered) hoveredRow = i;

            int rowColor = isPlaying ? COL_ROW_PLAYING : (hovered ? COL_ROW_HOVER : ((i % 2 == 0) ? COL_ROW_EVEN : COL_ROW_ODD));
            g.fill(listX, y, listX + listW, y + ROW_H, rowColor);

            // Checkbox
            int checkX = listX + 3;
            int checkY = y + 4;
            drawCheckbox(g, checkX, checkY, entry.isEnabled());

            // Name
            String nameDisplay = entry.getDisplayName();
            int maxNameW = listW - 80 - (entry.isCustom() ? 20 : 0);
            if (font.width(nameDisplay) > maxNameW) {
                nameDisplay = font.plainSubstrByWidth(nameDisplay, maxNameW - 6) + "...";
            }
            int nameColor = entry.isEnabled() ? COL_TEXT : COL_TEXT_DIM;
            if (isPlaying) nameColor = COL_GREEN;
            g.drawString(font, nameDisplay, listX + 18, y + 6, nameColor);

            // Buttons on the right
            int btnX = listX + listW - 2;

            // Delete / disable button (×)
            btnX -= 18;
            boolean hoverDel = mouseX >= btnX && mouseX < btnX + 16 && mouseY >= y + 2 && mouseY < y + ROW_H - 2;
            drawSmallButton(g, btnX, y + 2, 16, 16, "x", hoverDel, entry.isCustom() ? COL_RED : COL_TEXT_DIM);

            // Play button (►)
            btnX -= 20;
            boolean hoverPlay = mouseX >= btnX && mouseX < btnX + 18 && mouseY >= y + 2 && mouseY < y + ROW_H - 2;
            drawSmallButton(g, btnX, y + 2, 18, 16, isPlaying ? "||" : ">", hoverPlay, isPlaying ? COL_GREEN : COL_ACCENT);

            // Rename button (only for custom) [R]
            if (entry.isCustom()) {
                btnX -= 20;
                boolean hoverRen = mouseX >= btnX && mouseX < btnX + 18 && mouseY >= y + 2 && mouseY < y + ROW_H - 2;
                drawSmallButton(g, btnX, y + 2, 18, 16, "R", hoverRen, COL_ORANGE);
            }

            y += ROW_H;
        }

        // Fill remaining list area
        if (y < listY + listH) {
            g.fill(listX, y, listX + listW, listY + listH, COL_BG);
        }

        // Scrollbar
        if (entries.size() > visibleRows && visibleRows > 0) {
            int sbX = listX + listW - 3;
            int sbH = listH;
            g.fill(sbX, listY, sbX + 3, listY + sbH, 0xFF222233);
            int thumbH = Math.max(16, sbH * visibleRows / entries.size());
            int thumbY = listY + (sbH - thumbH) * scrollOffset / Math.max(1, entries.size() - visibleRows);
            g.fill(sbX, thumbY, sbX + 3, thumbY + thumbH, COL_ACCENT_DIM);
        }
    }

    private boolean isEntryPlaying(MusicEntry entry) {
        if (entry.isCustom()) {
            String current = CustomAudioPlayer.INSTANCE.getCurrentFile();
            return CustomAudioPlayer.INSTANCE.isPlaying()
                    && current != null && current.equals(entry.getFilePath());
        }
        return entry.getId().equals(RadioMusicManager.INSTANCE.getPlayingVanillaId());
    }

    private void drawCheckbox(GuiGraphics g, int x, int y, boolean checked) {
        g.fill(x, y, x + 10, y + 10, checked ? COL_CHECK_ON : COL_CHECK_OFF);
        g.fill(x + 1, y + 1, x + 9, y + 9, checked ? 0xFF66DD66 : 0xFF333344);
        if (checked) {
            g.fill(x + 3, y + 5, x + 5, y + 7, 0xFFFFFFFF);
            g.fill(x + 5, y + 3, x + 7, y + 7, 0xFFFFFFFF);
        }
    }

    private void drawSmallButton(GuiGraphics g, int x, int y, int w, int h, String label, boolean hovered, int color) {
        int bg = hovered ? 0xFF333355 : 0xFF222233;
        g.fill(x, y, x + w, y + h, bg);
        g.fill(x, y, x + w, y + 1, COL_BORDER);
        g.fill(x, y + h - 1, x + w, y + h, COL_BORDER);
        g.fill(x, y, x + 1, y + h, COL_BORDER);
        g.fill(x + w - 1, y, x + w, y + h, COL_BORDER);
        int textW = font.width(label);
        g.drawString(font, label, x + (w - textW) / 2, y + (h - font.lineHeight) / 2 + 1, color);
    }

    private void drawPanel(GuiGraphics g, int x, int y, int w, int h) {
        g.fill(x, y, x + w, y + h, COL_PANEL);
        // Border
        g.fill(x, y, x + w, y + 1, COL_BORDER);
        g.fill(x, y + h - 1, x + w, y + h, COL_BORDER);
        g.fill(x, y, x + 1, y + h, COL_BORDER);
        g.fill(x + w - 1, y, x + w, y + h, COL_BORDER);
    }

    private void drawBorderBottom(GuiGraphics g, int x, int y, int w) {
        g.fill(x, y, x + w, y + 1, COL_BORDER);
    }

    private void drawBorderTop(GuiGraphics g, int x, int y, int w) {
        g.fill(x, y, x + w, y + 1, COL_BORDER);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (renamingEntry != null) {
            if (!renameBox.isMouseOver(mouseX, mouseY)) {
                confirmRename();
            }
        }

        List<MusicEntry> entries = RadioMusicManager.INSTANCE.getEntries();
        int visibleRows = listH / ROW_H;
        int y = listY;
        boolean inCustomSection = false;
        boolean hasVanilla = entries.stream().anyMatch(e -> !e.isCustom());

        for (int i = scrollOffset; i < entries.size() && y < listY + listH; i++) {
            MusicEntry entry = entries.get(i);

            if (entry.isCustom() && hasVanilla && !inCustomSection) {
                inCustomSection = true;
                y += 12;
                if (y >= listY + listH) break;
            }

            if (mouseY >= y && mouseY < y + ROW_H && mouseX >= listX && mouseX < listX + listW) {
                int mx = (int) mouseX;
                int btnX = listX + listW - 2;

                // Delete / toggle button
                int delX = btnX - 18;
                if (mx >= delX && mx < delX + 16) {
                    if (entry.isCustom()) {
                        RadioMusicManager.INSTANCE.removeEntry(entry);
                    } else {
                        entry.setEnabled(!entry.isEnabled());
                        RadioMusicManager.INSTANCE.save();
                    }
                    return true;
                }

                // Play/stop button
                int playX = delX - 20;
                if (mx >= playX && mx < playX + 18) {
                    if (isEntryPlaying(entry)) {
                        RadioMusicManager.INSTANCE.stopAll();
                    } else if (entry.isCustom()) {
                        RadioMusicManager.INSTANCE.playCustom(entry);
                    } else {
                        RadioMusicManager.INSTANCE.playVanilla(entry);
                    }
                    return true;
                }

                // Rename button (custom only)
                if (entry.isCustom()) {
                    int renX = playX - 20;
                    if (mx >= renX && mx < renX + 18) {
                        startRename(entry, i, y);
                        return true;
                    }
                }

                // Checkbox click
                if (mx >= listX + 3 && mx < listX + 13) {
                    entry.setEnabled(!entry.isEnabled());
                    RadioMusicManager.INSTANCE.save();
                    return true;
                }
            }
            y += ROW_H;
        }

        return super.mouseClicked(mouseX, mouseY, button);
    }

    private void startRename(MusicEntry entry, int rowIndex, int rowY) {
        cancelRename();
        renamingEntry = entry;
        renameBox.setValue(entry.getDisplayName());
        renameBox.setVisible(true);
        renameBox.setFocused(true);

        int renameW = listW - 40;
        renameBox.setX(listX + 18);
        renameBox.setY(rowY + 1);
        renameBox.setWidth(renameW);
        setFocused(renameBox);
    }

    private void confirmRename() {
        if (renamingEntry != null) {
            String newName = renameBox.getValue().trim();
            if (!newName.isEmpty()) renamingEntry.setDisplayName(newName);
            RadioMusicManager.INSTANCE.save();
        }
        cancelRename();
    }

    private void cancelRename() {
        renamingEntry = null;
        renameBox.setVisible(false);
        renameBox.setValue("");
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (renamingEntry != null) {
            if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) {
                confirmRename();
                return true;
            }
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
                cancelRename();
                return true;
            }
            return renameBox.keyPressed(keyCode, scanCode, modifiers);
        }
        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            onClose();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (mouseX >= listX && mouseX < listX + listW && mouseY >= listY && mouseY < listY + listH) {
            int visibleRows = listH / ROW_H;
            int maxScroll = Math.max(0, RadioMusicManager.INSTANCE.getEntries().size() - visibleRows);
            scrollOffset = (int) Math.max(0, Math.min(maxScroll, scrollOffset - delta));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

}
