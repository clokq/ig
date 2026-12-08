package dev.phantom;

import com.google.gson.Gson;
import com.mojang.blaze3d.platform.InputConstants;
import java.io.IOException;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.block.entity.*;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public class Phantom implements ClientModInitializer {
    record Hit(Category cat, String id, Vec3 pos, long time) {}
    static class Config {
        int range = 512, storageMin = 4, susMin = 5, alpha = 208, accent = 0xFF9B5CFF;
        boolean sus = true, players = true, alert = true;
        Map<String, int[]> panels = new HashMap<>();
        boolean storage = true;
        Map<String, Integer> colors = new HashMap<>();
        boolean enabled = true, tracers = true, log = true;
        int seconds = 10, maxMarkers = 60;
        Set<String> hidden = new HashSet<>();
    }

    private static final Deque<Hit> HITS = new ArrayDeque<>();
    private static final Gson GSON = new Gson();
    private static Config cfg = new Config();
    private static int filter = -1; // -1 = all categories
    private static Object lastLevel;

    static class Site { String key, kind; double x, y, z; int hits; }
    private static final Map<String, Site> SITES = new HashMap<>();
    private static boolean dirty;
    private static int ticks;

    static Config config() { return cfg; }
    private static Set<UUID> seen = new HashSet<>();

    static void profile(int n, boolean write) {
        try {
            Path path = file("phantom-profile-" + n + ".json");
            if (write) Files.writeString(path, GSON.toJson(cfg));
            else if (Files.exists(path)) { cfg = GSON.fromJson(Files.readString(path), Config.class); save(); }
        } catch (Exception ignored) {}
    }

    /** Alerts once when another player appears. */
    private static void watch(Minecraft mc) {
        Set<UUID> now = new HashSet<>();
        for (var other : mc.level.players()) {
            if (other == mc.player) continue;
            now.add(other.getUUID());
            if (cfg.alert && !seen.contains(other.getUUID())) mc.player.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP, 1f, 0.6f);
        }
        seen = now;
    }

    /** Heuristic score for signs of player building in one chunk. */
    private static int score(LevelChunk chunk, int storage) {
        Block[] signs = {Blocks.CRAFTING_TABLE, Blocks.FARMLAND, Blocks.REDSTONE_WIRE, Blocks.NETHER_PORTAL,
                Blocks.ENCHANTING_TABLE, Blocks.BEACON, Blocks.ANVIL, Blocks.HOPPER, Blocks.TORCH};
        int score = Math.min(storage, 10);
        for (Block sign : signs)
            for (var section : chunk.getSections())
                if (!section.hasOnlyAir() && section.maybeHas(state -> state.is(sign))) {
                    score += sign == Blocks.BEACON || sign == Blocks.ENCHANTING_TABLE ? 4 : 1;
                    break;
                }
        return score;
    }
    static void clearSites() { SITES.clear(); dirty = true; }
    static int color(Category c) { return cfg.colors.getOrDefault(c.name(), c.color); }

    /** Separates saved sites by server and dimension. */
    private static String world(Minecraft mc) {
        var server = mc.getCurrentServer();
        return (server == null ? "local" : server.ip) + "|" + mc.level.dimension();
    }

    private static void site(Minecraft mc, String kind, Vec3 pos, int hits) {
        String key = world(mc) + "|" + kind + "|" + (Mth.floor(pos.x) >> 4) + "," + (Mth.floor(pos.z) >> 4);
        Site s = SITES.computeIfAbsent(key, k -> new Site());
        s.key = key; s.kind = kind; s.x = pos.x; s.y = pos.y; s.z = pos.z;
        s.hits = hits < 0 ? s.hits + 1 : hits;
        dirty = true;
    }

    /** Storage blocks in chunks the server has already sent; no sound needed. */
    private static void scan(Minecraft mc) {
        int r = Math.min(cfg.range >> 4, mc.options.renderDistance().get());
        int cx = mc.player.getBlockX() >> 4, cz = mc.player.getBlockZ() >> 4;
        for (int x = cx - r; x <= cx + r; x++) for (int z = cz - r; z <= cz + r; z++) {
            var chunk = mc.level.getChunkSource().getChunkNow(x, z);
            if (chunk == null) continue;
            int count = 0;
            Vec3 at = null;
            for (var be : chunk.getBlockEntities().values()) {
                if (be instanceof ChestBlockEntity || be instanceof BarrelBlockEntity || be instanceof ShulkerBoxBlockEntity
                        || be instanceof HopperBlockEntity || be instanceof AbstractFurnaceBlockEntity) {
                    count++;
                    at = Vec3.atCenterOf(be.getBlockPos());
                }
            }
            if (cfg.storage && count >= cfg.storageMin) site(mc, "STORAGE", at, count);
            if (cfg.sus) {
                int points = score(chunk, count);
                var pos = chunk.getPos();
                if (points >= cfg.susMin)
                    site(mc, "SUS", new Vec3(pos.getMiddleBlockX(), mc.player.getY(), pos.getMiddleBlockZ()), points);
            }
        }
    }

    private static List<Site> nearbySites(Minecraft mc) {
        String prefix = world(mc) + "|";
        return SITES.values().stream()
                .filter(s -> s.key.startsWith(prefix) && switch (s.kind) {
                    case "STORAGE" -> cfg.storage && s.hits >= cfg.storageMin;
                    case "SUS" -> cfg.sus && s.hits >= cfg.susMin;
                    default -> s.hits >= 3;
                })
                .filter(s -> mc.player.position().distanceTo(new Vec3(s.x, s.y, s.z)) <= cfg.range)
                .sorted(Comparator.comparingDouble(s -> mc.player.position().distanceToSqr(s.x, s.y, s.z)))
                .limit(20).toList();
    }

    private static Path file(String name) { return FabricLoader.getInstance().getConfigDir().resolve(name); }

    private static boolean visible(Category c) {
        return !cfg.hidden.contains(c.name()) && (filter < 0 || c.ordinal() == filter);
    }

    public static void detect(Category cat, String id, Vec3 pos) {
        Minecraft mc = Minecraft.getInstance();
        if (!cfg.enabled || cat == null || mc.level == null || cfg.hidden.contains(cat.name())) return;
        if (cat == Category.OPENING || cat == Category.PLACE || cat == Category.BREAK) site(mc, "ACTIVITY", pos, -1);
        // merge repeats of the same kind within 2 blocks
        HITS.removeIf(h -> h.cat() == cat && h.pos().distanceToSqr(pos) < 4);
        HITS.addFirst(new Hit(cat, id, pos, System.currentTimeMillis()));
        while (HITS.size() > cfg.maxMarkers) HITS.removeLast();
        if (cfg.log) {
            String line = String.format(Locale.ROOT, "%s,%s,%s,%s,%.1f,%.1f,%.1f%n", Instant.now(),
                    mc.level.dimension(), cat, id, pos.x, pos.y, pos.z);
            try { Files.writeString(file("phantom-detections.csv"), line, StandardOpenOption.CREATE, StandardOpenOption.APPEND); }
            catch (IOException ignored) {}
        }
    }

    static void save() {
        try { Files.writeString(file("phantom.json"), GSON.toJson(cfg)); } catch (IOException ignored) {}
    }

    @Override
    public void onInitializeClient() {
        try {
            Config loaded = GSON.fromJson(Files.readString(file("phantom.json")), Config.class);
            if (loaded != null) cfg = loaded;
        } catch (Exception e) { save(); }

        try {
            Site[] saved = GSON.fromJson(Files.readString(file("phantom-sites.json")), Site[].class);
            if (saved != null) for (Site s : saved) SITES.put(s.key, s);
        } catch (Exception ignored) {}

        var group = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("phantom", "main"));
        KeyMapping toggle = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.phantom.base_finder",
                InputConstants.Type.KEYSYM, InputConstants.KEY_B, group));
        KeyMapping cycle = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.phantom.filter",
                InputConstants.Type.KEYSYM, InputConstants.KEY_N, group));

        KeyMapping menu = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.phantom.menu",
                InputConstants.Type.KEYSYM, InputConstants.KEY_RSHIFT, group));

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            if (mc.level != lastLevel) { HITS.clear(); lastLevel = mc.level; }
            while (toggle.consumeClick()) { cfg.enabled = !cfg.enabled; HITS.clear(); save(); }
            while (cycle.consumeClick()) filter = filter + 1 >= Category.values().length ? -1 : filter + 1;
            while (menu.consumeClick()) mc.gui.setScreen(new ClickGui());
            if (++ticks % 40 == 0 && cfg.enabled && (cfg.storage || cfg.sus) && mc.player != null && mc.level != null) scan(mc);
            if (ticks % 200 == 0 && dirty) {
                try { Files.writeString(file("phantom-sites.json"), GSON.toJson(SITES.values())); dirty = false; }
                catch (IOException ignored) {}
            }
            if (cfg.players && mc.player != null && mc.level != null && ticks % 10 == 0) watch(mc);
            long cutoff = System.currentTimeMillis() - cfg.seconds * 1000L;
            HITS.removeIf(h -> h.time() < cutoff);
        });

        LevelRenderEvents.BEFORE_GIZMOS.register(context -> {
            var player = Minecraft.getInstance().player;
            if (!cfg.enabled || player == null) return;
            Vec3 from = player.getEyePosition().add(player.getLookAngle());
            if (cfg.players) for (var other : Minecraft.getInstance().level.players()) {
                if (other != player) Gizmos.cuboid(other.getBoundingBox(), GizmoStyle.stroke(0xFFFF2E55, 2f)).setAlwaysOnTop();
            }
            for (Site s : nearbySites(Minecraft.getInstance())) {
                Vec3 to = new Vec3(s.x, s.y, s.z), d = to.subtract(player.position());
                // far sites are drawn as a direction marker 96 blocks away
                Vec3 shown = d.length() > 96 ? player.position().add(d.normalize().scale(96)) : to;
                double size = d.length() > 96 ? 3 : 2;
                Gizmos.cuboid(AABB.ofSize(shown, size, size, size), GizmoStyle.stroke(0xFFFFFFFF, 2f)).setAlwaysOnTop();
            }
            for (Hit h : HITS) {
                if (!visible(h.cat())) continue;
                Gizmos.cuboid(AABB.ofSize(h.pos(), 1, 1, 1), GizmoStyle.stroke(color(h.cat()), 2f)).setAlwaysOnTop();
                if (cfg.tracers) Gizmos.line(from, h.pos(), color(h.cat()), 1f).setAlwaysOnTop();
            }
        });

        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("phantom", "sounds"), (g, delta) -> {
            Minecraft mc = Minecraft.getInstance();
            if (!cfg.enabled || mc.player == null) return;
            g.text(mc.font, "PHANTOM | " + (filter < 0 ? "ALL" : Category.values()[filter].name()), 6, 6, 0xFFB46CFF);
            int y = 18;
            if (cfg.players) for (var other : mc.level.players()) {
                if (other == mc.player || y > 62) continue;
                g.text(mc.font, String.format(Locale.ROOT, "PLAYER %s  %.0fm", other.getName().getString(),
                        mc.player.distanceTo(other)), 6, y, 0xFFFF2E55);
                y += 11;
            }
            for (Site s : nearbySites(mc).stream().limit(5).toList()) {
                g.text(mc.font, String.format(Locale.ROOT, "%s x%d  %.0fm  (%.0f %.0f %.0f)", s.kind, s.hits,
                        mc.player.position().distanceTo(new Vec3(s.x, s.y, s.z)), s.x, s.y, s.z), 6, y, 0xFFFFFFFF);
                y += 11;
            }
            for (Hit h : HITS) {
                if (!visible(h.cat())) continue;
                Vec3 d = h.pos().subtract(mc.player.position());
                float turn = Mth.wrapDegrees((float) Math.toDegrees(Math.atan2(-d.x, d.z)) - mc.player.getYRot());
                String dir = Math.abs(turn) < 45 ? "ahead" : Math.abs(turn) > 135 ? "behind" : turn > 0 ? "right" : "left";
                g.text(mc.font, String.format(Locale.ROOT, "%s  %.0fm %s  (%.0f %.0f %.0f)", h.cat(), d.length(), dir,
                        h.pos().x, h.pos().y, h.pos().z), 6, y, color(h.cat()));
                if ((y += 11) > 175) break;
            }
        });
    }
}
