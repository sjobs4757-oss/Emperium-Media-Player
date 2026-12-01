package me.bright.videoplayer;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.brigadier.arguments.StringArgumentType;
import me.bright.videoplayer.gui.BrowserScreen;
import me.bright.videoplayer.gui.OverlayEditorScreen;
import me.bright.videoplayer.gui.RoomsScreen;
import me.bright.videoplayer.gui.VideoOverlay;
import me.bright.videoplayer.gui.VideoSettingsScreen;
import me.bright.videoplayer.together.WatchTogether;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Video Player: needs only Fabric Loader and Fabric API (plus MCEF Modern for web links). */
public final class VideoPlayerMod implements ClientModInitializer {
    public static final String MOD_ID = "videoplayer";
    public static final Logger LOGGER = LoggerFactory.getLogger("Video Player");

    private static VideoPlayerConfig config;
    private static VideoProjector projector;
    private static WatchTogether together;
    private static KeyMapping settingsKey;
    private static KeyMapping pauseKey;
    private static KeyMapping browserKey;
    private static KeyMapping roomsKey;
    // Screens asked for by a command open on the next tick, after chat closes.
    private static Screen pendingScreen;

    public static VideoPlayerConfig config() {
        return config;
    }

    public static VideoProjector projector() {
        return projector;
    }

    public static WatchTogether together() {
        return together;
    }

    @Override
    public void onInitializeClient() {
        config = VideoPlayerConfig.load(FabricLoader.getInstance().getConfigDir().resolve("videoplayer.json"));
        projector = new VideoProjector(config);
        together = new WatchTogether(config);

        KeyMapping.Category category = KeyMapping.Category.register(
            Identifier.fromNamespaceAndPath(MOD_ID, "main")
        );
        settingsKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
            "key.videoplayer.settings", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_F7, category
        ));
        pauseKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
            "key.videoplayer.pause", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_F8, category
        ));
        browserKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
            "key.videoplayer.browser", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_F9, category
        ));
        roomsKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
            "key.videoplayer.rooms", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_F10, category
        ));

        ClientTickEvents.START_CLIENT_TICK.register(VideoPlayerMod::onTick);
        WorldRenderEvents.END_MAIN.register(context -> projector.onWorldRender(context));
        HudElementRegistry.attachElementBefore(
            VanillaHudElements.CHAT,
            Identifier.fromNamespaceAndPath(MOD_ID, "video_window"),
            (graphics, delta) -> VideoOverlay.renderHud(graphics)
        );
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> projector.onDisconnect());
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            together.disconnect();
            projector.stopPlayback(false);
            config.save();
        });
        AttackEntityCallback.EVENT.register((player, level, hand, entity, hit) -> {
            if (level.isClientSide()) {
                projector.onAttack(entity);
            }
            return InteractionResult.PASS;
        });
        registerCommands();
        LOGGER.info("Video Player loaded. Press F7 or type /video for settings.");
    }

    private static void onTick(Minecraft minecraft) {
        if (pendingScreen != null && minecraft.screen == null) {
            Screen screen = pendingScreen;
            pendingScreen = null;
            minecraft.setScreen(screen);
        }
        while (settingsKey.consumeClick()) {
            if (minecraft.screen == null) {
                minecraft.setScreen(new VideoSettingsScreen(null));
            }
        }
        while (pauseKey.consumeClick()) {
            projector.togglePause();
        }
        while (browserKey.consumeClick()) {
            if (minecraft.screen == null) {
                minecraft.setScreen(new BrowserScreen(null));
            }
        }
        while (roomsKey.consumeClick()) {
            if (minecraft.screen == null) {
                minecraft.setScreen(new RoomsScreen(null));
            }
        }
        projector.onTick(minecraft);
        together.tick(minecraft);
    }

    /** Called by the setScreen mixin. */
    public static Screen replaceScreen(Screen screen) {
        return projector == null ? screen : projector.replaceScreen(screen);
    }

    /** Called by the entity-event mixin. */
    public static void onEntityDeath(LivingEntity entity) {
        if (projector != null && entity.level().isClientSide()) {
            projector.onEntityDeath(entity);
        }
    }

    private static void registerCommands() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(
            ClientCommandManager.literal("video")
                .executes(context -> {
                    pendingScreen = new VideoSettingsScreen(null);
                    return 1;
                })
                .then(ClientCommandManager.literal("play").executes(context -> {
                    projector.startPlayback();
                    return 1;
                }))
                .then(ClientCommandManager.literal("pause").executes(context -> {
                    projector.togglePause();
                    return 1;
                }))
                .then(ClientCommandManager.literal("stop").executes(context -> {
                    projector.stopPlayback(true);
                    return 1;
                }))
                .then(ClientCommandManager.literal("corner")
                    .then(ClientCommandManager.literal("a").executes(context -> {
                        projector.saveCorner(true);
                        return 1;
                    }))
                    .then(ClientCommandManager.literal("b").executes(context -> {
                        projector.saveCorner(false);
                        return 1;
                    })))
                .then(ClientCommandManager.literal("clear").executes(context -> {
                    projector.clearScreen();
                    return 1;
                }))
                .then(ClientCommandManager.literal("window").executes(context -> {
                    pendingScreen = new OverlayEditorScreen(null);
                    return 1;
                }))
                .then(ClientCommandManager.literal("browser").executes(context -> {
                    pendingScreen = new BrowserScreen(null);
                    return 1;
                }))
                .then(ClientCommandManager.literal("room").executes(context -> {
                    pendingScreen = new RoomsScreen(null);
                    return 1;
                }))
                .then(ClientCommandManager.literal("file")
                    .then(ClientCommandManager.argument("source", StringArgumentType.greedyString())
                        .executes(context -> {
                            config.mediaFile = StringArgumentType.getString(context, "source").trim();
                            config.save();
                            VideoProjector.info("Video set to " + config.mediaFile);
                            return 1;
                        })))
        ));
    }
}
