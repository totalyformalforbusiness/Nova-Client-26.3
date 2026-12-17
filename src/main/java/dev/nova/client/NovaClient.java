package dev.nova.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;

/**
 * Nova menu: Right Shift opens a screen with a toggle per module.
 * Modules read their flag from NovaMenu.Settings.
 *
 * Hook-in: call NovaMenu.init() once from NovaClient.onInitializeClient().
 */
public final class NovaMenu {

    /** Module on/off flags. Add one line per new module. */
    public static final class Settings {
        public static boolean susChunk = true;
        public static boolean fullbright = false;
        public static boolean esp = false;
    }

    private static KeyMapping openKey;

    private NovaMenu() {}

    public static void init() {
        Fullbright.init();

        KeyMapping.Category category = KeyMapping.Category.register(
                Identifier.fromNamespaceAndPath("nova", "nova_client"));

        openKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.nova.open_menu",
                InputConstants.Type.KEYSYM,
                InputConstants.KEY_RSHIFT,
                category));

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (openKey.consumeClick()) {
                if (client.player != null && client.screen == null) {
                    Minecraft.getInstance().setScreen(new MenuScreen());
                }
            }
        });
    }

    /** Fullbright via a local night vision effect (client-side only, no mixins). */
    private static final class Fullbright {
        private static boolean applied = false;

        static void init() {
            ClientTickEvents.END_CLIENT_TICK.register(client -> {
                LocalPlayer p = client.player;
                if (p == null) {
                    applied = false;
                    return;
                }
                if (Settings.fullbright) {
                    MobEffectInstance cur = p.getEffect(MobEffects.NIGHT_VISION);
                    if (cur == null || cur.getDuration() <= 220) {
                        p.addEffect(new MobEffectInstance(MobEffects.NIGHT_VISION, 400, 0, false, false, false));
                    }
                    applied = true;
                } else if (applied) {
                    p.removeEffect(MobEffects.NIGHT_VISION);
                    applied = false;
                }
            });
        }
    }

    /** The menu itself: one toggle button per module. */
    private static final class MenuScreen extends Screen {
        private Button susButton;
        private Button fullbrightButton;
        private Button espButton;

        MenuScreen() {
            super(Component.literal("Nova Client"));
        }

        private static Component label(String name, boolean on) {
            return Component.literal(name + ": " + (on ? "ON" : "OFF"));
        }

        @Override
        protected void init() {
            int w = 160;
            int h = 20;
            int x = this.width / 2 - w / 2;
            int y = this.height / 2 - 40;

            susButton = Button.builder(label("Sus Chunk", Settings.susChunk), b -> {
                Settings.susChunk = !Settings.susChunk;
                b.setMessage(label("Sus Chunk", Settings.susChunk));
            }).bounds(x, y, w, h).build();

            fullbrightButton = Button.builder(label("Fullbright", Settings.fullbright), b -> {
                Settings.fullbright = !Settings.fullbright;
                b.setMessage(label("Fullbright", Settings.fullbright));
            }).bounds(x, y + 26, w, h).build();

            espButton = Button.builder(label("ESP", Settings.esp), b -> {
                Settings.esp = !Settings.esp;
                b.setMessage(label("ESP", Settings.esp));
            }).bounds(x, y + 52, w, h).build();

            addRenderableWidget(susButton);
            addRenderableWidget(fullbrightButton);
            addRenderableWidget(espButton);
        }

        @Override
        public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
            super.extractRenderState(graphics, mouseX, mouseY, delta);
            graphics.text(this.font, "Nova Client", this.width / 2 - 30, this.height / 2 - 60, 0xFFFFFFFF, true);
        }
    }
}
