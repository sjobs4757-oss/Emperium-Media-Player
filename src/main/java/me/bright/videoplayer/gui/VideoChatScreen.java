package me.bright.videoplayer.gui;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.input.MouseButtonEvent;

/** Vanilla chat with the active Video Player and scrub controls above it. */
public final class VideoChatScreen extends ChatScreen {
    private VideoChatScreen(String initial, boolean isDraft) {
        super(initial, isDraft);
    }

    /**
     * Copies the two constructor values from a newly opened vanilla chat.
     * Finding fields by protected type keeps this compatible with runtime-remapped
     * Minecraft names while retaining command prefixes and restored drafts.
     */
    public static VideoChatScreen copyOf(ChatScreen source) {
        try {
            Field initialField = findProtectedField(String.class);
            Field draftField = findProtectedField(boolean.class);
            if (!initialField.trySetAccessible() || !draftField.trySetAccessible()) {
                return null;
            }
            return new VideoChatScreen(
                (String) initialField.get(source),
                draftField.getBoolean(source)
            );
        } catch (ReflectiveOperationException | SecurityException exception) {
            return null;
        }
    }

    private static Field findProtectedField(Class<?> type) throws NoSuchFieldException {
        for (Field field : ChatScreen.class.getDeclaredFields()) {
            if (field.getType() == type && Modifier.isProtected(field.getModifiers())) {
                return field;
            }
        }
        throw new NoSuchFieldException("Protected ChatScreen field of type " + type.getName());
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        graphics.nextStratum();
        VideoOverlay.renderInteractive(graphics, getFont(), mouseX, mouseY);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (event.button() == 0 && VideoOverlay.beginScrub(event.x(), event.y())) {
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
        if (event.button() == 0 && VideoOverlay.updateScrub(event.x(), event.y())) {
            return true;
        }
        return super.mouseDragged(event, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (event.button() == 0 && VideoOverlay.endScrub(event.x(), event.y())) {
            return true;
        }
        return super.mouseReleased(event);
    }

    @Override
    public void removed() {
        VideoOverlay.cancelScrub();
        super.removed();
    }
}
