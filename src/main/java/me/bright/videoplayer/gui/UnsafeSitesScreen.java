package me.bright.videoplayer.gui;

import me.bright.videoplayer.VideoPlayerConfig;
import me.bright.videoplayer.VideoPlayerMod;
import me.bright.videoplayer.gui.ui.Ui;
import me.bright.videoplayer.gui.ui.UiButton;
import me.bright.videoplayer.gui.ui.UiPanelScreen;
import me.bright.videoplayer.gui.ui.UiToggle;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

/**
 * The warning shown before allowing unknown websites in rooms (/video unsafe).
 * Turning it on needs an explicit "I understand"; turning it off is one click.
 */
public final class UnsafeSitesScreen extends UiPanelScreen {
    private static final String WARNING = "Rooms normally only open trusted sites. This lets a room leader open "
        + "any website in your game.\n\n"
        + "Unknown streaming sites often carry malicious ads, pop-ups and redirects, and the built-in browser "
        + "has some of Chromium's protections relaxed. Any site you're sent to sees your IP address. Many host "
        + "videos without permission, which may be illegal where you live.\n\n"
        + "Only use it with people you trust. Unknown sites play only when everyone in the room turns this on; "
        + "local network addresses stay blocked.";

    private UiToggle understood;
    private UiButton confirm;
    private boolean compact;

    public UnsafeSitesScreen(Screen parent) {
        super(Component.literal("Unknown websites"), parent);
    }

    private static VideoPlayerConfig config() {
        return VideoPlayerMod.config();
    }

    @Override
    protected void init() {
        layoutPanel(460, 320, 0, false);
        compact = panelH < 300;
        int footerY = panelBottom() - (compact ? 9 : pad) - 22;
        int half = (formW - 6) / 2;

        if (config().roomAllowAnySite) {
            confirm = addRenderableWidget(UiButton.primary("Turn off", half, b -> {
                config().roomAllowAnySite = false;
                config().save();
                onClose();
            }));
            confirm.setPosition(formX, footerY);
        } else {
            understood = new UiToggle("I understand the risks", false, formW, null, v -> { });
            understood.setPosition(formX, footerY - 8 - understood.getHeight());
            addRenderableWidget(understood);
            confirm = addRenderableWidget(UiButton.primary("Allow unknown sites", half, b -> {
                if (understood.value()) {
                    config().roomAllowAnySite = true;
                    config().save();
                    onClose();
                }
            }));
            confirm.setPosition(formX, footerY);
            confirm.active = false;
        }
        UiButton cancel = addRenderableWidget(UiButton.secondary(config().roomAllowAnySite ? "Keep on" : "Cancel",
            formW - half - 6, b -> onClose()));
        cancel.setPosition(formX + half + 6, footerY);
    }

    @Override
    public void tick() {
        super.tick();
        if (understood != null && confirm != null) {
            confirm.active = understood.value();
        }
    }

    @Override
    protected void renderPanelContents(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        int headerCentre = panelY + (compact ? 14 : 18);
        int x = Ui.dotLabel(g, font, "Emperium Media Player", formX, headerCentre, Ui.ACCENT, Ui.TEXT);
        Ui.dotLabel(g, font, "Warning", x + 22, headerCentre, Ui.BAD, Ui.TEXT);

        boolean on = config().roomAllowAnySite;
        int titleY = panelY + (compact ? 30 : 40);
        String title = on ? "Unknown websites are allowed" : "Allow unknown websites?";
        if (compact) {
            Ui.text(g, font, title, formX, titleY, on ? Ui.WARN : Ui.TEXT);
        } else {
            Ui.title(g, font, title, formX, titleY, on ? Ui.WARN : Ui.TEXT);
        }

        int y = titleY + (compact ? font.lineHeight + 6 : Ui.titleHeight(font) + 10);
        int footerY = panelBottom() - (compact ? 9 : pad) - 22;
        int bottom = footerY - (understood != null ? understood.getHeight() + 12 : 6);
        String text = on
            ? "Rooms can open any public website in your game when everyone in the room has this on. "
                + "Turn it off to go back to trusted sites only."
            : WARNING;
        for (String paragraph : text.split("\n\n")) {
            for (FormattedCharSequence line : font.split(Component.literal(paragraph), formW)) {
                if (y + font.lineHeight > bottom) {
                    return;
                }
                g.drawString(font, line, formX, y, Ui.TEXT_MUTED, false);
                y += font.lineHeight + (compact ? 1 : 2);
            }
            y += compact ? 3 : 5;
        }
    }
}
