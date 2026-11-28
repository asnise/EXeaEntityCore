package com.exea.entity.core.hud;

import com.exea.entity.core.manager.EXActiveEntity;
import com.exea.entity.core.model.BoneNode;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.persistence.PersistentDataType;

/**
 * A hitbox the size of the model. The driver's own hitbox is a mob's (a husk is 0.6 × 1.95), often far
 * smaller than the model and below a floating body, so players swing at the model and hit nothing.
 * An {@link Interaction} entity sized to the model rides the carrier; {@code HitProxyListener} turns an
 * attack or a projectile on it into a hit on the driver, so every damage rule (other plugins included)
 * still runs on the driver.
 *
 * <p>Size: meta {@code hitbox} {@code {"width": w, "height": h}}, else measured from the mesh bones'
 * pivots (plus room for their meshes), never smaller than the driver. {@code "hitbox": false} = none.
 */
public final class HitProxy {

    /** PDC on the Interaction: the driver's UUID. */
    public static NamespacedKey KEY;

    private static final int CHECK_TICKS = 10;

    private final EXActiveEntity active;
    private final float width, height;
    private Interaction box;
    private int tick;

    public HitProxy(EXActiveEntity active, com.google.gson.JsonElement spec) {
        this.active = active;
        double w = Double.NaN, h = Double.NaN;
        if (spec != null && spec.isJsonObject()) {
            var o = spec.getAsJsonObject();
            if (o.has("width")) w = o.get("width").getAsDouble();
            if (o.has("height")) h = o.get("height").getAsDouble();
        }
        if (Double.isNaN(w) || Double.isNaN(h)) {
            double maxR = 0, top = 0;
            for (BoneNode b : active.getModelStructure().getAllBones()) {
                if (!b.hasMesh()) continue;
                var p = b.getPivot();
                maxR = Math.max(maxR, Math.max(Math.abs(p.x), Math.abs(p.z)) / 16.0);
                top = Math.max(top, p.y / 16.0);
            }
            if (Double.isNaN(w)) w = Math.min(6.0, 2 * maxR + 0.5);
            if (Double.isNaN(h)) h = Math.min(8.0, top + 0.5);
        }
        var root = active.getRootEntity();
        this.width = (float) Math.max(w, root.getWidth());
        this.height = (float) Math.max(h, root.getHeight());
    }

    public static boolean enabled(com.google.gson.JsonElement spec) {
        return spec == null || !(spec.isJsonPrimitive() && spec.getAsJsonPrimitive().isBoolean() && !spec.getAsBoolean());
    }

    public void tick() {
        if (++tick % CHECK_TICKS != 1) return;
        Entity carrier = active.getRenderer().getCarrier();
        if (carrier == null || !carrier.isValid() || active.isDying()) {
            if (active.isDying()) remove();
            return;
        }
        if (box == null || !box.isValid() || box.getWorld() != carrier.getWorld()) {
            if (box != null && box.isValid()) box.remove();
            box = carrier.getWorld().spawn(carrier.getLocation(), Interaction.class, i -> {
                i.setInteractionWidth(width);
                i.setInteractionHeight(height);
                i.setResponsive(true);
                i.setPersistent(false);
                i.addScoreboardTag("exea_bone");
                i.getPersistentDataContainer().set(KEY, PersistentDataType.STRING, active.getRootEntity().getUniqueId().toString());
            });
            carrier.addPassenger(box);
        } else if (box.getVehicle() != carrier) {
            box.teleport(carrier.getLocation());
            carrier.addPassenger(box);
        }
    }

    public void remove() {
        if (box != null && box.isValid()) box.remove();
        box = null;
    }
}
