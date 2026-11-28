package com.exea.entity.core.ost;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.bukkit.SoundCategory;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.ToIntFunction;

/**
 * One parsed {@code models/<id>_ost.json}: the music a model plays to nearby players while it lives
 * (docs/FORMATS.md §3). A model without the file has no music. Immutable after loading.
 *
 * @param start        SPAWN = as soon as players are near; COMBAT = after it first takes a hit or targets a player
 * @param defaultTrack track for phases not listed in {@code phases} (and for models without phases)
 * @param phases       moveset phase id → track id
 * @param onDeath      track played once when it dies, or null = the music just stops
 */
public record OstDefinition(String modelId, boolean enabled, double radius, double leaveRadius, Start start,
                            SoundCategory category, float volume, boolean silenceVanilla,
                            Map<String, Track> tracks, String defaultTrack, Map<String, String> phases,
                            String onDeath) {

    public enum Start { SPAWN, COMBAT }

    /**
     * @param sound       sound event key, e.g. {@code exea:ost.vaelith.seven_strikes}
     * @param lengthTicks how long one play lasts (0 = unknown: it plays once and never loops)
     * @param loop        play it again when it ends
     * @param delayTicks  silence before it starts after a switch (e.g. while a phase-change animation plays)
     */
    public record Track(String id, String sound, int lengthTicks, boolean loop, int delayTicks) { }

    /**
     * @param lengthOf ticks of a sound event read from the pack (0 if not found); used when a track has no "length"
     */
    static OstDefinition parse(String modelId, JsonObject j, ToIntFunction<String> lengthOf, Consumer<String> warn) {
        Map<String, Track> tracks = new LinkedHashMap<>();
        JsonObject t = j.has("tracks") && j.get("tracks").isJsonObject() ? j.getAsJsonObject("tracks") : new JsonObject();
        for (Map.Entry<String, JsonElement> e : t.entrySet()) {
            String id = e.getKey().toLowerCase(Locale.ROOT);
            JsonObject o;
            if (e.getValue().isJsonPrimitive()) {
                o = new JsonObject();
                o.addProperty("sound", e.getValue().getAsString());
            } else if (e.getValue().isJsonObject()) {
                o = e.getValue().getAsJsonObject();
            } else {
                warn.accept("track \"" + id + "\" must be a sound key or an object; skipped");
                continue;
            }
            if (!o.has("sound")) {
                warn.accept("track \"" + id + "\" has no \"sound\"; skipped");
                continue;
            }
            String sound = o.get("sound").getAsString().trim().toLowerCase(Locale.ROOT);
            int length = o.has("length") ? (int) Math.round(o.get("length").getAsDouble() * 20) : lengthOf.applyAsInt(sound);
            boolean loop = !o.has("loop") || o.get("loop").getAsBoolean();
            if (length <= 0 && loop) {
                warn.accept("track \"" + id + "\": length of " + sound + " is unknown (not an .ogg in the EXea pack); "
                        + "add \"length\" (seconds) or it plays once without looping");
            }
            int delay = o.has("delay") ? (int) Math.round(o.get("delay").getAsDouble() * 20) : 0;
            tracks.put(id, new Track(id, sound, Math.max(0, length), loop && length > 0, Math.max(0, delay)));
        }
        if (tracks.isEmpty()) {
            warn.accept("no usable tracks; this model plays no music");
            return null;
        }
        String def = j.has("default") ? j.get("default").getAsString().toLowerCase(Locale.ROOT) : tracks.keySet().iterator().next();
        if (!tracks.containsKey(def)) {
            warn.accept("default track \"" + def + "\" is not in tracks; using the first one");
            def = tracks.keySet().iterator().next();
        }
        Map<String, String> phases = new HashMap<>();
        if (j.has("phases") && j.get("phases").isJsonObject()) {
            for (Map.Entry<String, JsonElement> e : j.getAsJsonObject("phases").entrySet()) {
                String track = e.getValue().getAsString().toLowerCase(Locale.ROOT);
                if (tracks.containsKey(track)) phases.put(e.getKey().toLowerCase(Locale.ROOT), track);
                else warn.accept("phase \"" + e.getKey() + "\" uses unknown track \"" + track + "\"; ignored");
            }
        }
        String onDeath = null;
        if (j.has("on_death")) {
            String d = j.get("on_death").getAsString().toLowerCase(Locale.ROOT);
            if (tracks.containsKey(d)) onDeath = d;
            else if (!d.equals("stop")) warn.accept("on_death \"" + d + "\" is not a track; the music just stops");
        }
        double radius = j.has("radius") ? Math.max(1, j.get("radius").getAsDouble()) : 48;
        double leave = j.has("leave_radius") ? Math.max(radius, j.get("leave_radius").getAsDouble()) : radius * 1.3;
        Start start = Start.COMBAT;
        if (j.has("start")) {
            try {
                start = Start.valueOf(j.get("start").getAsString().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ex) {
                warn.accept("start must be \"spawn\" or \"combat\"; using combat");
            }
        }
        SoundCategory category = SoundCategory.RECORDS;
        if (j.has("category")) {
            String c = j.get("category").getAsString().toUpperCase(Locale.ROOT);
            try {
                category = SoundCategory.valueOf(c.equals("RECORD") ? "RECORDS" : c);
            } catch (IllegalArgumentException ex) {
                warn.accept("unknown category \"" + c + "\"; using records");
            }
        }
        float volume = j.has("volume") ? (float) Math.max(0, j.get("volume").getAsDouble()) : 1f;
        return new OstDefinition(modelId, !j.has("enabled") || j.get("enabled").getAsBoolean(), radius, leave, start,
                category, volume, !j.has("silence_vanilla") || j.get("silence_vanilla").getAsBoolean(),
                Map.copyOf(tracks), def, Map.copyOf(phases), onDeath);
    }

    /** Track for a moveset phase (null phase = the default track). */
    public Track trackFor(String phase) {
        String id = phase == null ? null : phases.get(phase.toLowerCase(Locale.ROOT));
        return tracks.get(id != null ? id : defaultTrack);
    }
}
