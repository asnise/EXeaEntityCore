package com.exea.entity.core.ost;

import com.exea.entity.core.manager.EXActiveEntity;
import com.exea.entity.core.manager.EntityManager;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.SoundCategory;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Plays each model's soundtrack ({@code models/<id>_ost.json}) to the players near it, in step with
 * the fight: it starts on spawn or on the first hit, switches track when the moveset phase changes
 * (for every listener at the same tick), loops each track by its length, and stops or plays a death
 * track when the entity dies. Minecraft cannot loop or seek a sound, so the plugin replays the track
 * when its length has passed, and a player who walks in mid-fight hears the current track from its start.
 *
 * <p>Switches, in order: config {@code ost.enabled} (server), the file's {@code enabled} (model),
 * {@link #setEntityMusic} (one entity, API), {@code /ost off} (one player, saved on the player).
 * A player hears one entity at a time: the first one that reached them.
 *
 * <p>Main thread only.
 */
public final class OstManager implements Listener {

    private static final OstManager INSTANCE = new OstManager();
    /** Membership (who is in range) is checked every this many ticks; starts and loops every tick. */
    private static final int SCAN_TICKS = 10;
    /** While someone listens, vanilla background music is stopped this often (it would play on top). */
    private static final int SILENCE_TICKS = 100;

    public static OstManager get() {
        return INSTANCE;
    }

    private JavaPlugin plugin;
    private NamespacedKey offKey;
    private BukkitTask task;
    private long now;
    private final Map<String, OstDefinition> defs = new TreeMap<>();
    private final Map<UUID, Session> sessions = new HashMap<>();
    /** Player → the entity whose music they hear. */
    private final Map<UUID, UUID> owner = new HashMap<>();
    private final Set<UUID> mutedEntities = new HashSet<>();
    /** Player → tick before which nothing starts for them (the client is still loading). */
    private final Map<UUID, Long> holdUntil = new HashMap<>();

    public void start(JavaPlugin plugin) {
        this.plugin = plugin;
        this.offKey = new NamespacedKey(plugin, "ost_off");
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        reload();
        if (task != null) task.cancel();
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
    }

    public void shutdown() {
        if (task != null) task.cancel();
        task = null;
        for (Session s : sessions.values()) s.stopAll();
        sessions.clear();
        owner.clear();
    }

    /** Reloads every {@code _ost.json}. Music that is playing stops and starts again with the new file. */
    public void reload() {
        if (plugin == null) return;
        for (Session s : sessions.values()) s.stopAll();
        sessions.clear();
        owner.clear();
        defs.clear();
        try {
            java.net.URL jarUrl = OstManager.class.getProtectionDomain().getCodeSource().getLocation();
            try (java.util.jar.JarFile jar = new java.util.jar.JarFile(new File(jarUrl.toURI()))) {
                var entries = jar.entries();
                while (entries.hasMoreElements()) {
                    String name = entries.nextElement().getName();
                    if (name.startsWith("models/") && name.endsWith("_ost.json")) {
                        try (InputStream in = plugin.getResource(name)) {
                            if (in != null) load(idOf(name.substring("models/".length())), in, "jar:" + name);
                        }
                    }
                }
            }
        } catch (Exception e) {
            plugin.getLogger().warning("[EXea] Could not list soundtracks in the plugin jar: " + e.getMessage());
        }
        File[] files = new File(plugin.getDataFolder(), "models").listFiles((d, n) -> n.endsWith("_ost.json"));
        if (files != null) {
            for (File f : files) {
                try (InputStream in = Files.newInputStream(f.toPath())) {
                    load(idOf(f.getName()), in, "models/" + f.getName());
                } catch (Exception e) {
                    plugin.getLogger().warning("[EXea] " + f + ": " + e.getMessage());
                }
            }
        }
        if (!defs.isEmpty()) plugin.getLogger().info("[EXea] Soundtracks: " + defs.keySet());
    }

    private static String idOf(String fileName) {
        return fileName.substring(0, fileName.length() - "_ost.json".length()).toLowerCase(Locale.ROOT);
    }

    private void load(String id, InputStream in, String where) {
        try (InputStreamReader r = new InputStreamReader(in, StandardCharsets.UTF_8)) {
            JsonObject j = JsonParser.parseReader(r).getAsJsonObject();
            OstDefinition d = OstDefinition.parse(id, j, this::lengthTicks,
                    msg -> plugin.getLogger().warning("[EXea] " + where + ": " + msg));
            if (d != null) defs.put(id, d);
            else defs.remove(id);
        } catch (Exception e) {
            plugin.getLogger().warning("[EXea] " + where + ": not valid JSON (" + e.getMessage() + "); skipped");
        }
    }

    // ------------------------------------------------------------------ public switches

    public boolean serverEnabled() {
        return plugin != null && plugin.getConfig().getBoolean("ost.enabled", true);
    }

    public OstDefinition definition(String modelId) {
        return defs.get(modelId);
    }

    public Set<String> ids() {
        return defs.keySet();
    }

    /** Turns one entity's music off (false) or back on. It is on by default when its model has a soundtrack. */
    public void setEntityMusic(UUID entity, boolean on) {
        if (on) {
            mutedEntities.remove(entity);
        } else if (mutedEntities.add(entity)) {
            Session s = sessions.remove(entity);
            if (s != null) s.stopAll();
        }
    }

    public boolean isEntityMusic(UUID entity) {
        return !mutedEntities.contains(entity);
    }

    /** A player's own switch (/ost), kept in their player data. */
    public boolean isPlayerMusic(Player p) {
        return !p.getPersistentDataContainer().has(offKey, PersistentDataType.BYTE);
    }

    public void setPlayerMusic(Player p, boolean on) {
        if (on) {
            p.getPersistentDataContainer().remove(offKey);
        } else {
            p.getPersistentDataContainer().set(offKey, PersistentDataType.BYTE, (byte) 1);
            UUID e = owner.get(p.getUniqueId());
            Session s = e == null ? null : sessions.get(e);
            if (s != null) s.drop(p.getUniqueId(), true);
        }
    }

    /** What a player hears now: "vaelith: battle", or null. */
    public String nowPlaying(Player p) {
        UUID e = owner.get(p.getUniqueId());
        Session s = e == null ? null : sessions.get(e);
        return s == null || s.track == null ? null : s.def.modelId() + ": " + s.track.id();
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID e = owner.get(event.getPlayer().getUniqueId());
        Session s = e == null ? null : sessions.get(e);
        if (s != null) s.drop(event.getPlayer().getUniqueId(), false);
        holdUntil.remove(event.getPlayer().getUniqueId());
    }

    // The client stops every sound when it respawns, changes world or (re)loads a resource pack, but the
    // server would still count the track as playing until its end. These restart it for that player
    // once the client is ready, at the current phase's track.

    @EventHandler
    public void onJoin(org.bukkit.event.player.PlayerJoinEvent event) {
        restartFor(event.getPlayer(), 60);
    }

    @EventHandler
    public void onRespawn(org.bukkit.event.player.PlayerRespawnEvent event) {
        restartFor(event.getPlayer(), 20);
    }

    @EventHandler
    public void onWorldChange(org.bukkit.event.player.PlayerChangedWorldEvent event) {
        restartFor(event.getPlayer(), 40);
    }

    @EventHandler
    public void onPack(org.bukkit.event.player.PlayerResourcePackStatusEvent event) {
        var st = event.getStatus();
        if (st == org.bukkit.event.player.PlayerResourcePackStatusEvent.Status.SUCCESSFULLY_LOADED
                || st == org.bukkit.event.player.PlayerResourcePackStatusEvent.Status.DISCARDED
                || st == org.bukkit.event.player.PlayerResourcePackStatusEvent.Status.ACCEPTED) {
            restartFor(event.getPlayer(), st == org.bukkit.event.player.PlayerResourcePackStatusEvent.Status.ACCEPTED ? 200 : 20);
        }
    }

    /** Marks the player's track as not playing and waits {@code ticks} before (re)starting it. */
    private void restartFor(Player p, int ticks) {
        holdUntil.put(p.getUniqueId(), now + ticks);
        UUID e = owner.get(p.getUniqueId());
        Session s = e == null ? null : sessions.get(e);
        if (s != null) s.restart(p);
    }

    // ------------------------------------------------------------------ tick

    private void tick() {
        now++;
        boolean scan = now % SCAN_TICKS == 0;
        Map<UUID, EXActiveEntity> active = EntityManager.getInstance().getActiveEntities();
        if (scan) {
            for (Iterator<Map.Entry<UUID, Session>> it = sessions.entrySet().iterator(); it.hasNext(); ) {
                Map.Entry<UUID, Session> e = it.next();
                EXActiveEntity a = active.get(e.getKey());
                boolean off = !serverEnabled() || mutedEntities.contains(e.getKey());
                if (off || a == null || a.isRemoved()) {
                    // A death track keeps playing after the body is gone; everything else stops.
                    if (!off && e.getValue().dead) e.getValue().release();
                    else e.getValue().stopAll();
                    it.remove();
                }
            }
            if (!serverEnabled()) return;
            for (Map.Entry<UUID, EXActiveEntity> e : active.entrySet()) {
                EXActiveEntity a = e.getValue();
                OstDefinition d = defs.get(a.getTemplateId());
                if (d == null || !d.enabled() || a.isRemoved() || mutedEntities.contains(e.getKey())) continue;
                Session s = sessions.computeIfAbsent(e.getKey(), k -> new Session(k, d));
                s.scan(a);
            }
        }
        for (Session s : sessions.values()) s.play();
    }

    // ------------------------------------------------------------------ one entity

    private final class Session {
        final UUID entity;
        final OstDefinition def;
        boolean engaged;
        boolean dead;
        OstDefinition.Track track;
        /** Tick the current track may start (a switch's delay). */
        long trackFrom;
        final Map<UUID, Listening> listeners = new HashMap<>();

        Session(UUID entity, OstDefinition def) {
            this.entity = entity;
            this.def = def;
        }

        void scan(EXActiveEntity a) {
            if (a.isDying()) {
                if (!dead) {
                    dead = true;
                    OstDefinition.Track t = def.onDeath() == null ? null : def.tracks().get(def.onDeath());
                    switchTo(t == null ? null : new OstDefinition.Track(t.id(), t.sound(), t.lengthTicks(), false, t.delayTicks()));
                }
                return; // nobody new joins a dying entity's music
            }
            if (!engaged) engaged = def.start() == OstDefinition.Start.SPAWN || inCombat(a);
            if (!engaged) return;
            OstDefinition.Track want = def.trackFor(a.getPhase());
            if (track == null || !want.id().equals(track.id())) switchTo(want);

            LivingEntity root = a.getRootEntity();
            double in = def.radius() * def.radius();
            double out = def.leaveRadius() * def.leaveRadius();
            for (Iterator<Map.Entry<UUID, Listening>> it = listeners.entrySet().iterator(); it.hasNext(); ) {
                Map.Entry<UUID, Listening> e = it.next();
                Player p = Bukkit.getPlayer(e.getKey());
                if (p == null || !p.getWorld().equals(root.getWorld())
                        || p.getLocation().distanceSquared(root.getLocation()) > out || !isPlayerMusic(p)) {
                    if (p != null) e.getValue().stop(p);
                    owner.remove(e.getKey(), entity);
                    it.remove();
                }
            }
            for (Player p : root.getWorld().getPlayers()) {
                UUID id = p.getUniqueId();
                if (listeners.containsKey(id) || owner.containsKey(id) || !isPlayerMusic(p)) continue;
                if (p.getLocation().distanceSquared(root.getLocation()) > in) continue;
                owner.put(id, entity);
                listeners.put(id, new Listening());
            }
        }

        private boolean inCombat(EXActiveEntity a) {
            if (!a.getDamageByAttacker().isEmpty()) return true;
            return a.getRootEntity() instanceof Mob m && m.getTarget() instanceof Player;
        }

        /** Every listener stops the old track; the new one starts for all of them on the same tick. */
        void switchTo(OstDefinition.Track t) {
            for (Map.Entry<UUID, Listening> e : listeners.entrySet()) {
                Player p = Bukkit.getPlayer(e.getKey());
                if (p != null) e.getValue().stop(p);
            }
            track = t;
            trackFrom = now + (t == null ? 0 : t.delayTicks());
        }

        void play() {
            if (track == null) return;
            for (Map.Entry<UUID, Listening> e : listeners.entrySet()) {
                Listening l = e.getValue();
                if (l.done || now < trackFrom) continue;
                if (l.playing != null && (track.lengthTicks() <= 0 || now < l.endsAt)) {
                    if (def.silenceVanilla() && now >= l.silenceAt) {
                        Player p = Bukkit.getPlayer(e.getKey());
                        if (p != null) silenceVanilla(p);
                        l.silenceAt = now + SILENCE_TICKS;
                    }
                    continue;
                }
                if (l.playing != null && !track.loop()) {
                    l.done = true;
                    continue;
                }
                Player p = Bukkit.getPlayer(e.getKey());
                if (p == null || p.isDead()) continue;
                Long hold = holdUntil.get(e.getKey());
                if (hold != null) {
                    if (now < hold) continue;
                    holdUntil.remove(e.getKey());
                }
                if (def.silenceVanilla()) silenceVanilla(p);
                p.playSound(p, track.sound(), def.category(), def.volume(), 1f);
                l.playing = track.sound();
                l.endsAt = (l.endsAt > 0 && now - l.endsAt < SCAN_TICKS ? l.endsAt : now) + track.lengthTicks();
                l.silenceAt = now + SILENCE_TICKS;
            }
        }

        private void silenceVanilla(Player p) {
            if (def.category() != SoundCategory.MUSIC) p.stopSound(SoundCategory.MUSIC);
        }

        void drop(UUID player, boolean stopSound) {
            Listening l = listeners.remove(player);
            owner.remove(player, entity);
            Player p = Bukkit.getPlayer(player);
            if (l != null && stopSound && p != null) l.stop(p);
        }

        void stopAll() {
            for (UUID id : new HashSet<>(listeners.keySet())) drop(id, true);
        }

        /** The client lost the sound: stop it (in case it did not) and play the current track again. */
        void restart(Player p) {
            Listening l = listeners.get(p.getUniqueId());
            if (l != null && !l.done) l.stop(p);
        }

        /** Frees the listeners for other entities' music without stopping what they hear. */
        void release() {
            for (UUID id : new HashSet<>(listeners.keySet())) drop(id, false);
        }

        private final class Listening {
            String playing;
            long endsAt;
            long silenceAt;
            boolean done;

            void stop(Player p) {
                if (playing != null) p.stopSound(playing, def.category());
                playing = null;
                endsAt = 0;
                done = false;
            }
        }
    }

    // ------------------------------------------------------------------ track length from the pack

    /**
     * Ticks one play of a sound event lasts, read from its first .ogg in the EXea pack
     * ({@code plugins/EXeaEntityCore/pack/} first, then the jar's {@code exeapack/}). 0 if not found.
     */
    private int lengthTicks(String soundKey) {
        int colon = soundKey.indexOf(':');
        String ns = colon < 0 ? "minecraft" : soundKey.substring(0, colon);
        String event = colon < 0 ? soundKey : soundKey.substring(colon + 1);
        byte[] soundsJson = packFile("assets/" + ns + "/sounds.json");
        if (soundsJson == null) return 0;
        try {
            JsonObject sounds = JsonParser.parseString(new String(soundsJson, StandardCharsets.UTF_8)).getAsJsonObject();
            if (!sounds.has(event)) return 0;
            JsonElement first = sounds.getAsJsonObject(event).getAsJsonArray("sounds").get(0);
            String name = first.isJsonObject() ? first.getAsJsonObject().get("name").getAsString() : first.getAsString();
            int c = name.indexOf(':');
            String fileNs = c < 0 ? "minecraft" : name.substring(0, c);
            String path = c < 0 ? name : name.substring(c + 1);
            byte[] ogg = packFile("assets/" + fileNs + "/sounds/" + path + ".ogg");
            double seconds = ogg == null ? 0 : OggLength.seconds(ogg);
            return (int) Math.round(seconds * 20);
        } catch (Exception e) {
            return 0;
        }
    }

    private byte[] packFile(String path) {
        try {
            File f = new File(new File(plugin.getDataFolder(), "pack"), path);
            if (f.isFile()) return Files.readAllBytes(f.toPath());
            try (InputStream in = plugin.getResource("exeapack/" + path)) {
                return in == null ? null : in.readAllBytes();
            }
        } catch (Exception e) {
            return null;
        }
    }
}
