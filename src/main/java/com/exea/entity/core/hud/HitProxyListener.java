package com.exea.entity.core.hud;

import com.exea.entity.core.manager.EXActiveEntity;
import com.exea.entity.core.manager.EntityManager;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import org.bukkit.Bukkit;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Trident;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.persistence.PersistentDataType;

import java.util.UUID;

/** Turns hits on a model's {@link HitProxy} into hits on its driver. */
public final class HitProxyListener implements Listener {

    /** The live driver behind a hit proxy, or null. */
    private static LivingEntity driverOf(Entity e) {
        if (!(e instanceof Interaction i) || HitProxy.KEY == null) return null;
        String id = i.getPersistentDataContainer().get(HitProxy.KEY, PersistentDataType.STRING);
        if (id == null) return null;
        Entity d = Bukkit.getEntity(UUID.fromString(id));
        EXActiveEntity a = d == null ? null : EntityManager.getInstance().getActiveEntity(d);
        return a == null || a.isDying() || !(d instanceof LivingEntity l) || !l.isValid() ? null : l;
    }

    /**
     * A melee swing at the proxy becomes a normal player attack on the driver: the weapon, attack
     * charge, crit, enchantments and every plugin's damage handling apply as if the driver was hit.
     * Not ignoreCancelled: Paper fires this event already cancelled for an Interaction
     * ({@code willAttack} is false because an Interaction only records the attack).
     */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onAttack(PrePlayerAttackEntityEvent event) {
        if (!(event.getAttacked() instanceof Interaction)) return;
        LivingEntity driver = driverOf(event.getAttacked());
        if (driver == null) return;
        event.setCancelled(true);
        event.getPlayer().attack(driver);
    }

    /** Nothing damages the proxy itself (some servers fire a damage event for an Interaction). */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Interaction i && i.getPersistentDataContainer().has(HitProxy.KEY)) event.setCancelled(true);
    }

    /**
     * An arrow that lands on the proxy hits the driver with the arrow's vanilla damage (speed × damage);
     * the arrow is used up. Other projectiles fly on through the proxy (and hit the driver if they reach it).
     */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onProjectile(ProjectileHitEvent event) {
        if (event.getHitEntity() == null) return;
        LivingEntity driver = driverOf(event.getHitEntity());
        if (driver == null) {
            if (event.getHitEntity() instanceof Interaction i && i.getPersistentDataContainer().has(HitProxy.KEY)) event.setCancelled(true);
            return;
        }
        event.setCancelled(true);
        if (!(event.getEntity() instanceof AbstractArrow arrow) || arrow instanceof Trident) return;
        if (arrow.getShooter() instanceof Entity shooter && shooter.equals(driver)) return;
        double amount = Math.ceil(Math.max(0, Math.min(Integer.MAX_VALUE, arrow.getVelocity().length() * arrow.getDamage())));
        if (arrow.isCritical()) amount += Math.random() * (amount / 2 + 2);
        DamageSource.Builder src = DamageSource.builder(DamageType.ARROW).withDirectEntity(arrow);
        if (arrow.getShooter() instanceof Entity shooter) src.withCausingEntity(shooter);
        driver.damage(amount, src.build());
        arrow.remove();
    }
}
