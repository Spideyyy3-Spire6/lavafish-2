package com.lavafish;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.projectile.FishingHook;
import net.minecraft.world.item.FishingRodItem;
import net.minecraft.world.item.component.SwingAnimation;

import java.util.Random;

public class LavaFish implements ClientModInitializer {

    private static final int WAND_SLOT = 3;      // put your veil wand in hotbar slot 3
    private static final int MIN_MANA = 350;
    private static final int VEIL_INTERVAL = 70;
    private static final int CAST_TIMEOUT = 40;
    private static final int BITE_TIMEOUT = 500;

    private enum State { IDLE, CASTING, WAITING, REEL_DELAY, REELING }

    private final Random rng = new Random();

    private KeyMapping toggleKey;
    private boolean enabled = false;
    private int rodSlot = 0;
    private int veilCooldown = 0;
    private int veilStep = 0;
    private int reactDelay = 0;
    private State state = State.IDLE;
    private int timer = 0;
    private double lastBobberY = 0;
    private boolean openMenu = false;

    @Override
    public void onInitializeClient() {
        KeyMapping.Category category = KeyMapping.Category.register(
                Identifier.fromNamespaceAndPath("lavafish", "main"));
        toggleKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.lavafish.toggle", InputConstants.Type.KEYBOARD, InputConstants.KEY_F8, category));
        ClientTickEvents.END_CLIENT_TICK.register(this::onTick);
        // The chat closes after a command, so open the menu on the next tick.
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, context) ->
                dispatcher.register(ClientCommands.literal("lavafish").executes(command -> {
                    openMenu = true;
                    return 1;
                })));
    }

    private void onTick(Minecraft client) {
        while (toggleKey.consumeClick()) {
            openMenu = true;
        }
        if (openMenu) {
            openMenu = false;
            client.gui.setScreen(new Menu());
        }
        if (!enabled) return;
        if (client.player == null || client.level == null || client.gameMode == null) return;
        if (client.gui.screen() != null) return;

        if (veilCooldown > 0) veilCooldown--;
        if (veilStep > 0) { stepVeil(client); return; }
        if (shouldVeil(client)) { veilStep = 1; stepVeil(client); return; }

        if (!(client.player.getMainHandItem().getItem() instanceof FishingRodItem)) return;

        FishingHook bobber = client.player.fishing;

        switch (state) {
            case IDLE -> {
                use(client);
                state = State.CASTING;
                timer = 0;
            }
            case CASTING -> {
                timer++;
                if (bobber != null) {
                    state = State.WAITING;
                    timer = 0;
                    lastBobberY = bobber.getY();
                } else if (timer > CAST_TIMEOUT) {
                    state = State.IDLE;
                    timer = 0;
                }
            }
            case WAITING -> {
                timer++;
                if (bobber == null || bobber.isRemoved()) {
                    state = State.IDLE;
                    timer = 0;
                    break;
                }
                double dy = bobber.getY() - lastBobberY;
                lastBobberY = bobber.getY();
                if (dy < -0.12 || bobber.getDeltaMovement().y < -0.08 || timer > BITE_TIMEOUT) {
                    reactDelay = 3 + rng.nextInt(5);
                    state = State.REEL_DELAY;
                    timer = 0;
                }
            }
            case REEL_DELAY -> {
                timer++;
                if (timer >= reactDelay) {
                    use(client);
                    state = State.REELING;
                    timer = 0;
                }
            }
            case REELING -> {
                timer++;
                if (timer > 6) { state = State.IDLE; timer = 0; }
            }
        }
    }

    private void toggle(Minecraft client) {
        enabled = !enabled;
        state = State.IDLE;
        timer = 0;
        veilStep = 0;
        veilCooldown = 0;
        if (enabled && client.player != null) {
            rodSlot = client.player.getInventory().getSelectedSlot();
        }
        msg(client, enabled ? "ON" : "OFF");
    }

    private Component label() {
        return Component.literal("Autofisher: " + (enabled ? "ON" : "OFF"));
    }

    private class Menu extends Screen {
        Menu() {
            super(Component.literal("LavaFish"));
        }

        @Override
        protected void init() {
            addRenderableWidget(new StringWidget(width / 2 - 100, height / 2 - 40, 200, 20, title, font));
            addRenderableWidget(Button.builder(label(), button -> {
                toggle(minecraft);
                button.setMessage(label());
            }).bounds(width / 2 - 100, height / 2 - 12, 200, 20).build());
            addRenderableWidget(Button.builder(Component.literal("Close"), button -> onClose())
                    .bounds(width / 2 - 100, height / 2 + 14, 200, 20).build());
        }

        @Override
        public boolean isPauseScreen() {
            return false;
        }
    }

    private boolean shouldVeil(Minecraft client) {
        if (veilCooldown > 0) return false;
        if (client.player.experienceLevel < MIN_MANA) return false;
        if (client.player.fishing == null && state == State.IDLE) return false;
        return true;
    }

    private void stepVeil(Minecraft client) {
        switch (veilStep) {
            case 1 -> {
                if (client.player.getInventory().getSelectedSlot() != WAND_SLOT - 1) {
                    client.player.getInventory().setSelectedSlot(WAND_SLOT - 1);
                }
                veilStep = 2;
            }
            case 2 -> {
                if (client.player.getMainHandItem().getHoverName().getString().contains("Fire Veil")) {
                    use(client);
                    veilCooldown = VEIL_INTERVAL + rng.nextInt(20);
                } else {
                    veilCooldown = 100;
                }
                veilStep = 3;
            }
            case 3 -> {
                if (client.player.getInventory().getSelectedSlot() != rodSlot) {
                    client.player.getInventory().setSelectedSlot(rodSlot);
                }
                veilStep = 0;
            }
            default -> veilStep = 0;
        }
    }

    private void use(Minecraft client) {
        client.gameMode.useItem(client.player, InteractionHand.MAIN_HAND);
        client.player.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, true);
    }

    private void msg(Minecraft client, String s) {
        if (client.player != null) {
            client.gui.hud.setOverlayMessage(Component.literal("[fish] " + s), false);
        }
    }
}
