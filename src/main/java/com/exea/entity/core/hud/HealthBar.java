package com.exea.entity.core.hud;

import com.exea.entity.core.manager.EXActiveEntity;
import com.exea.entity.core.model.BoneNode;
import com.exea.entity.core.model.EntityMeta;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Color;
import org.bukkit.attribute.Attribute;
import org.bukkit.boss.BossBar;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * Shows one EXea entity's health the ways its {@link HealthBarSpec} asks:
 * <ul>
 *   <li>TEXT: a floating text above the top of the model, riding the model's carrier so it moves with it.
 *       It is drawn through the model, so the bones never hide it (the vanilla name tag sits at the
 *       driver's head, inside a tall model).</li>
 *   <li>NAME: the driver's vanilla name tag.</li>
 *   <li>BOSSBAR: a boss bar for players within its radius.</li>
 * </ul>
 * Refreshed every 4 ticks from the driver's real health, so heals, phase changes and other plugins'
 * damage show too. Main thread only.
 */
public final class HealthBar {

    private static final int REFRESH_TICKS = 4;
    private static final int BOSS_SCAN_TICKS = 10;

    private final EXActiveEntity active;
    private HealthBarSpec spec;
    private TextDisplay text;
    private BossBar boss;
    private final Set<UUID> bossViewers = new HashSet<>();
    private int tick;
    private String lastText;
    private double modelTop = Double.NaN;

    public HealthBar(EXActiveEntity active, HealthBarSpec spec) {
        this.active = active;
        this.spec = spec;
    }

    public HealthBarSpec spec() {
        return spec;
    }

    /** Switches how this entity shows its health (API / command); takes effect now. */
    public void setSpec(HealthBarSpec spec) {
        this.spec = spec;
        lastText = null;
        update(true);
    }

    /** Refreshes everything now (on spawn, after a phase change). */
    public void refresh() {
        update(true);
    }

    public void tick() {
        if (++tick % REFRESH_TICKS == 0) update(tick % BOSS_SCAN_TICKS < REFRESH_TICKS);
    }

    /** Last refresh when the death sequence starts (0 HP). */
    public void onDeath() {
        update(false);
    }

    public void remove() {
        if (text != null && text.isValid()) text.remove();
        text = null;
        if (boss != null) boss.removeAll();
        boss = null;
        bossViewers.clear();
    }

    private void update(boolean scanBoss) {
        LivingEntity root = active.getRootEntity();
        if (root == null || !root.isValid()) return;
        EntityMeta m = active.getMeta();
        Set<HealthBarSpec.Type> types = m.nameVisible() ? spec.types() : Set.of();
        double max = maxHealth(root, m);
        double hp = active.isDying() ? 0 : Math.max(0, root.getHealth());

        // NAME: the vanilla tag (the custom name is always kept for death messages and other plugins)
        String line = color(fill(spec.format(), m, hp, max));
        if (!line.equals(root.getCustomName())) root.setCustomName(line);
        boolean nameTag = types.contains(HealthBarSpec.Type.NAME);
        if (root.isCustomNameVisible() != nameTag) root.setCustomNameVisible(nameTag);

        // TEXT
        if (types.contains(HealthBarSpec.Type.TEXT)) {
            Entity carrier = active.getRenderer().getCarrier();
            if (carrier != null && carrier.isValid()) {
                if (text == null || !text.isValid()) {
                    text = spawnText(carrier);
                    lastText = null;
                } else if (text.getVehicle() != carrier) {
                    if (text.getWorld() != carrier.getWorld()) {
                        text.remove();
                        text = spawnText(carrier);
                        lastText = null;
                    } else {
                        text.teleport(carrier.getLocation());
                        carrier.addPassenger(text);
                    }
                }
                if (!line.equals(lastText)) {
                    text.setText(line);
                    lastText = line;
                }
            }
        } else if (text != null) {
            if (text.isValid()) text.remove();
            text = null;
        }

        // BOSSBAR
        if (types.contains(HealthBarSpec.Type.BOSSBAR)) {
            String title = color(fill(spec.bossTitle(), m, hp, max));
            if (boss == null) {
                boss = Bukkit.createBossBar(title, spec.bossColor(), spec.bossStyle());
            } else {
                if (!title.equals(boss.getTitle())) boss.setTitle(title);
                if (boss.getColor() != spec.bossColor()) boss.setColor(spec.bossColor());
                if (boss.getStyle() != spec.bossStyle()) boss.setStyle(spec.bossStyle());
            }
            boss.setProgress(max <= 0 ? 0 : Math.max(0, Math.min(1, hp / max)));
            if (scanBoss) scanBossViewers(root);
        } else if (boss != null) {
            boss.removeAll();
            boss = null;
            bossViewers.clear();
        }
    }

    private void scanBossViewers(LivingEntity root) {
        double r2 = spec.bossRadius() * spec.bossRadius();
        Set<UUID> now = new HashSet<>();
        for (Player p : root.getWorld().getPlayers()) {
            if (p.getLocation().distanceSquared(root.getLocation()) <= r2) now.add(p.getUniqueId());
        }
        for (UUID id : new HashSet<>(bossViewers)) {
            if (!now.contains(id)) {
                Player p = Bukkit.getPlayer(id);
                if (p != null) boss.removePlayer(p);
                bossViewers.remove(id);
            }
        }
        for (UUID id : now) {
            if (bossViewers.add(id)) {
                Player p = Bukkit.getPlayer(id);
                if (p != null) boss.addPlayer(p);
            }
        }
    }

    private TextDisplay spawnText(Entity carrier) {
        float y = (float) textHeight();
        TextDisplay t = carrier.getWorld().spawn(carrier.getLocation(), TextDisplay.class, d -> {
            d.setPersistent(false);
            d.setBillboard(Display.Billboard.CENTER);
            d.setSeeThrough(true);
            d.setShadowed(true);
            d.setDefaultBackground(false);
            d.setBackgroundColor(Color.fromARGB(96, 0, 0, 0));
            d.setViewRange(1.0f);
            d.setTeleportDuration(1);
            d.addScoreboardTag("exea_bone");
            d.setTransformation(new Transformation(new Vector3f(0, y, 0), new AxisAngle4f(), new Vector3f(1, 1, 1), new AxisAngle4f()));
        });
        carrier.addPassenger(t);
        return t;
    }

    /** Spec height, else the highest bone pivot of the model plus room for its mesh. */
    private double textHeight() {
        if (!Double.isNaN(spec.height())) return spec.height();
        if (Double.isNaN(modelTop)) {
            double top = 0;
            for (BoneNode b : active.getModelStructure().getAllBones()) {
                if (b.hasMesh()) top = Math.max(top, b.getPivot().y / 16.0);
            }
            double hitbox = active.getRootEntity().getHeight();
            modelTop = Math.max(top + 0.7, hitbox + 0.3);
        }
        return modelTop;
    }

    private static double maxHealth(LivingEntity root, EntityMeta m) {
        var a = root.getAttribute(Attribute.MAX_HEALTH);
        return a != null ? a.getValue() : m.health();
    }

    private String fill(String f, EntityMeta m, double hp, double max) {
        double frac = max <= 0 ? 0 : Math.max(0, Math.min(1, hp / max));
        ChatColor c = frac > 0.5 ? ChatColor.GREEN : frac > 0.2 ? ChatColor.YELLOW : ChatColor.RED;
        String bar = "";
        if (f.contains("{bar}")) {
            int full = (int) Math.round(frac * spec.barLength());
            bar = c + spec.barChar().repeat(full) + ChatColor.DARK_GRAY + spec.barChar().repeat(spec.barLength() - full);
        }
        String phase = active.getPhase();
        return f.replace("{name}", m.nameColor() + m.displayName() + ChatColor.RESET)
                .replace("{hp}", String.valueOf((int) Math.ceil(hp)))
                .replace("{max}", String.valueOf((int) Math.round(max)))
                .replace("{percent}", String.valueOf((int) Math.ceil(frac * 100)))
                .replace("{bar}", bar)
                .replace("{phase}", phase == null ? "" : phase);
    }

    private static String color(String s) {
        return ChatColor.translateAlternateColorCodes('&', s);
    }
}
