package com.example.hudmod;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.ChestBlockEntity;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ingame.GenericContainerScreen;
import net.minecraft.client.network.PlayerListEntry;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.inventory.Inventory;
import net.minecraft.item.ItemStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.ActionResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.chunk.WorldChunk;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class HudModClient implements ClientModInitializer {

    // ---------- Ключ-карты ----------
    enum CardColor {
        RED("Красная", 0xFFFF5555, new String[]{"красн", "red"}),
        GREEN("Зелёная", 0xFF55FF55, new String[]{"зелен", "зелён", "green"}),
        BLUE("Голубая", 0xFF55FFFF, new String[]{"голуб", "син", "blue", "cyan"});

        final String label;
        final int argb;
        final String[] words;

        CardColor(String label, int argb, String[] words) {
            this.label = label;
            this.argb = argb;
            this.words = words;
        }
    }

    // Если на вашем сервере карты называются иначе, добавьте слова сюда
    private static final String[] CARD_WORDS = {"карт", "key", "card"};
    private static final int SCAN_RADIUS = 48;

    private static final Map<BlockPos, CardColor> FOUND = new LinkedHashMap<>();
    private static BlockPos lastClicked = null;
    private static int tickCounter = 0;

    @Override
    @SuppressWarnings("deprecation")
    public void onInitializeClient() {
        // запоминаем, по какому блоку кликнули (откроется этот сундук)
        UseBlockCallback.EVENT.register((player, world, hand, hit) -> {
            if (world.isClient()) {
                lastClicked = hit.getBlockPos().toImmutable();
            }
            return ActionResult.PASS;
        });

        ClientTickEvents.END_CLIENT_TICK.register(HudModClient::onTick);
        HudRenderCallback.EVENT.register((context, tickDelta) -> render(context));
    }

    // ---------- Логика ----------
    private static CardColor detect(ItemStack stack) {
        if (stack.isEmpty()) return null;
        String name = stack.getName().getString().toLowerCase();

        boolean isCard = false;
        for (String w : CARD_WORDS) {
            if (name.contains(w)) {
                isCard = true;
                break;
            }
        }
        if (!isCard) return null;

        for (CardColor c : CardColor.values()) {
            for (String w : c.words) {
                if (name.contains(w)) return c;
            }
        }
        return null;
    }

    private static void onTick(MinecraftClient client) {
        if (client.player == null || client.world == null) return;

        // Ручной режим: смотрим в сундук, который вы открыли
        if (lastClicked != null && client.currentScreen instanceof GenericContainerScreen screen) {
            Inventory inv = screen.getScreenHandler().getInventory();
            CardColor found = null;
            for (int i = 0; i < inv.size(); i++) {
                CardColor c = detect(inv.getStack(i));
                if (c != null) {
                    found = c;
                    break;
                }
            }
            if (found != null) FOUND.put(lastClicked, found);
            else FOUND.remove(lastClicked);
        }

        if (++tickCounter % 40 == 0) autoScan(client);
    }

    /** Авто-поиск. РАБОТАЕТ ТОЛЬКО В ОДИНОЧНОЙ ИГРЕ (встроенный сервер). */
    private static void autoScan(MinecraftClient client) {
        MinecraftServer server = client.getServer();
        if (server == null) return;

        ServerWorld sw = server.getWorld(client.world.getRegistryKey());
        if (sw == null) return;

        BlockPos me = client.player.getBlockPos();
        int cr = SCAN_RADIUS >> 4;
        int cx0 = me.getX() >> 4;
        int cz0 = me.getZ() >> 4;

        Map<BlockPos, CardColor> result = new LinkedHashMap<>();

        try {
            for (int cx = cx0 - cr; cx <= cx0 + cr; cx++) {
                for (int cz = cz0 - cr; cz <= cz0 + cr; cz++) {
                    WorldChunk chunk = sw.getChunkManager().getWorldChunk(cx, cz);
                    if (chunk == null) continue;

                    for (BlockEntity be : new ArrayList<>(chunk.getBlockEntities().values())) {
                        if (!(be instanceof ChestBlockEntity chest)) continue;

                        BlockPos p = be.getPos();
                        long dx = p.getX() - me.getX();
                        long dy = p.getY() - me.getY();
                        long dz = p.getZ() - me.getZ();
                        if (dx * dx + dy * dy + dz * dz > (long) SCAN_RADIUS * SCAN_RADIUS) continue;

                        for (int i = 0; i < chest.size(); i++) {
                            CardColor c = detect(chest.getStack(i));
                            if (c != null) {
                                result.put(p.toImmutable(), c);
                                break;
                            }
                        }
                    }
                }
            }
        } catch (Exception ignored) {
            return;
        }

        FOUND.clear();
        FOUND.putAll(result);
    }

    // ---------- Отрисовка ----------
    private static void render(DrawContext g) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.options.hudHidden) return;

        drawWatermark(g, mc);
        drawPotions(g, mc);
        drawArmor(g, mc);
        drawCards(g, mc);
    }

    private static void drawWatermark(DrawContext g, MinecraftClient mc) {
        TextRenderer tr = mc.textRenderer;
        List<String> parts = new ArrayList<>();
        parts.add("HudMod");
        parts.add(mc.player.getName().getString());
        parts.add(mc.getCurrentFps() + " fps");

        if (mc.getNetworkHandler() != null) {
            PlayerListEntry info = mc.getNetworkHandler().getPlayerListEntry(mc.player.getUuid());
            if (info != null) parts.add(info.getLatency() + " ms");
        }

        parts.add(mc.getCurrentServerEntry() != null ? mc.getCurrentServerEntry().address : "singleplayer");

        String text = String.join(" | ", parts);
        int w = tr.getWidth(text);

        g.fill(4, 4, 4 + w + 8, 18, 0x90000000);
        g.fill(4, 4, 4 + w + 8, 5, 0xFF55AAFF);
        g.drawTextWithShadow(tr, text, 8, 8, 0xFFFFFFFF);
    }

    private static void drawPotions(DrawContext g, MinecraftClient mc) {
        TextRenderer tr = mc.textRenderer;
        int y = 24;

        for (StatusEffectInstance e : mc.player.getStatusEffects()) {
            String name = e.getEffectType().value().getName().getString();
            int lvl = e.getAmplifier() + 1;
            int secs = e.getDuration() / 20;
            String time = e.isInfinite() ? "inf" : String.format("%d:%02d", secs / 60, secs % 60);

            String line = name + " " + lvl + " - " + time;
            int w = tr.getWidth(line);

            g.fill(4, y - 2, 4 + w + 8, y + 10, 0x90000000);
            int color = (!e.isInfinite() && secs <= 10) ? 0xFFFF5555 : 0xFFFFFFFF;
            g.drawTextWithShadow(tr, line, 8, y, color);
            y += 14;
        }
    }

    private static void drawArmor(DrawContext g, MinecraftClient mc) {
        TextRenderer tr = mc.textRenderer;
        EquipmentSlot[] slots = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};

        int x = g.getScaledWindowWidth() / 2 + 60;
        int y = g.getScaledWindowHeight() - 52;

        for (int i = 0; i < slots.length; i++) {
            ItemStack stack = mc.player.getEquippedStack(slots[i]);
            if (stack.isEmpty()) continue;

            int ix = x + i * 20;
            g.drawItem(stack, ix, y);

            if (stack.isDamageable()) {
                int left = stack.getMaxDamage() - stack.getDamage();
                float pct = (float) left / stack.getMaxDamage();
                int color = pct > 0.5f ? 0xFF55FF55 : pct > 0.2f ? 0xFFFFFF55 : 0xFFFF5555;
                String s = String.valueOf(left);
                g.drawTextWithShadow(tr, s, ix + 8 - tr.getWidth(s) / 2, y + 17, color);
            }
        }
    }

    private static void drawCards(DrawContext g, MinecraftClient mc) {
        if (FOUND.isEmpty()) return;
        TextRenderer tr = mc.textRenderer;
        int y = 6;

        String title = "Ключ-карты";
        g.drawTextWithShadow(tr, title, g.getScaledWindowWidth() - tr.getWidth(title) - 6, y, 0xFFFFFFFF);
        y += 12;

        BlockPos me = mc.player.getBlockPos();
        for (Map.Entry<BlockPos, CardColor> e : FOUND.entrySet()) {
            BlockPos p = e.getKey();
            CardColor c = e.getValue();
            double dx = p.getX() - me.getX();
            double dy = p.getY() - me.getY();
            double dz = p.getZ() - me.getZ();
            int dist = (int) Math.sqrt(dx * dx + dy * dy + dz * dz);

            String line = c.label + "  " + p.getX() + " " + p.getY() + " " + p.getZ() + "  (" + dist + " м)";
            g.drawTextWithShadow(tr, line, g.getScaledWindowWidth() - tr.getWidth(line) - 6, y, c.argb);
            y += 11;
        }
    }
}
