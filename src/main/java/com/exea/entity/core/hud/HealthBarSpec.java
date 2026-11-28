package com.exea.entity.core.hud;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.configuration.ConfigurationSection;

import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;

/**
 * How one model shows its health (meta key {@code health_bar}, docs/API.md "Health bar"). Unset values
 * come from config {@code health_bar.*}.
 *
 * <pre>
 * "health_bar": {
 *   "type": ["text", "bossbar"],            // text | name | bossbar | none (one or a list)
 *   "height": 3.8,                          // text: blocks above the driver's feet (default: top of the model)
 *   "format": "{name} {bar} &amp;f{hp}/{max}", // text and name tag; &amp; colour codes
 *   "bar_length": 20, "bar_char": "|",
 *   "bossbar": { "title": "{name}  {hp} / {max}", "color": "purple", "style": "segmented_10", "radius": 48 }
 * }
 * </pre>
 * Placeholders: {name} (coloured display name), {hp}, {max}, {percent}, {bar} (coloured), {phase}.
 *
 * @param height text height in blocks, or NaN = from the model
 */
public record HealthBarSpec(Set<Type> types, double height, String format, int barLength, String barChar,
                            String bossTitle, BarColor bossColor, BarStyle bossStyle, double bossRadius) {

    public enum Type { TEXT, NAME, BOSSBAR }

    /** Built-in defaults, then config {@code health_bar} on top. */
    public static HealthBarSpec defaults(ConfigurationSection c) {
        HealthBarSpec d = new HealthBarSpec(EnumSet.of(Type.TEXT), Double.NaN, "{name} &f{hp}&7/&f{max}", 20, "|",
                "{name}  &f{hp} / {max}", BarColor.RED, BarStyle.SEGMENTED_10, 48);
        if (c == null) return d;
        Set<Type> types = d.types;
        if (c.isList("type")) types = types(c.getStringList("type"), d.types);
        else if (c.isString("type")) types = types(java.util.List.of(c.getString("type")), d.types);
        return new HealthBarSpec(types, d.height, c.getString("format", d.format), c.getInt("bar_length", d.barLength),
                c.getString("bar_char", d.barChar), c.getString("bossbar.title", d.bossTitle),
                color(c.getString("bossbar.color"), d.bossColor), style(c.getString("bossbar.style"), d.bossStyle),
                c.getDouble("bossbar.radius", d.bossRadius));
    }

    /** This spec with the keys set in a meta's {@code health_bar} object (or a type string / list) replacing it. */
    public HealthBarSpec with(JsonElement e) {
        if (e == null || e.isJsonNull()) return this;
        if (!e.isJsonObject()) return withTypes(typesOf(e));
        JsonObject o = e.getAsJsonObject();
        JsonObject b = o.has("bossbar") && o.get("bossbar").isJsonObject() ? o.getAsJsonObject("bossbar") : new JsonObject();
        return new HealthBarSpec(
                o.has("type") ? typesOf(o.get("type")) : types,
                o.has("height") ? o.get("height").getAsDouble() : height,
                o.has("format") ? o.get("format").getAsString() : format,
                o.has("bar_length") ? Math.max(1, o.get("bar_length").getAsInt()) : barLength,
                o.has("bar_char") ? o.get("bar_char").getAsString() : barChar,
                b.has("title") ? b.get("title").getAsString() : bossTitle,
                b.has("color") ? color(b.get("color").getAsString(), bossColor) : bossColor,
                b.has("style") ? style(b.get("style").getAsString(), bossStyle) : bossStyle,
                b.has("radius") ? b.get("radius").getAsDouble() : bossRadius);
    }

    public HealthBarSpec withTypes(Set<Type> t) {
        return new HealthBarSpec(t, height, format, barLength, barChar, bossTitle, bossColor, bossStyle, bossRadius);
    }

    private Set<Type> typesOf(JsonElement e) {
        java.util.List<String> names = new java.util.ArrayList<>();
        if (e.isJsonArray()) for (JsonElement x : e.getAsJsonArray()) names.add(x.getAsString());
        else names.add(e.getAsString());
        return types(names, types);
    }

    /** "text", "name", "bossbar", "none" (case-insensitive); unknown names are ignored. */
    public static Set<Type> types(Iterable<String> names, Set<Type> fallback) {
        EnumSet<Type> out = EnumSet.noneOf(Type.class);
        boolean any = false;
        java.util.List<String> parts = new java.util.ArrayList<>();
        for (String n : names) if (n != null) parts.addAll(java.util.Arrays.asList(n.split("[,\\s]+")));
        for (String n : parts) {
            if (n.isBlank()) continue;
            String k = n.trim().toUpperCase(Locale.ROOT);
            if (k.equals("NONE")) { any = true; continue; }
            try {
                out.add(Type.valueOf(k.equals("NAMETAG") ? "NAME" : k.equals("BOSS_BAR") ? "BOSSBAR" : k));
                any = true;
            } catch (IllegalArgumentException ignored) {
            }
        }
        return any ? Set.copyOf(out) : fallback;
    }

    private static BarColor color(String s, BarColor d) {
        if (s == null) return d;
        try { return BarColor.valueOf(s.trim().toUpperCase(Locale.ROOT)); } catch (IllegalArgumentException e) { return d; }
    }

    private static BarStyle style(String s, BarStyle d) {
        if (s == null) return d;
        String k = s.trim().toUpperCase(Locale.ROOT);
        if (k.equals("PROGRESS") || k.equals("SOLID")) return BarStyle.SOLID;
        if (k.matches("NOTCHED_\\d+")) k = k.replace("NOTCHED_", "SEGMENTED_");
        try { return BarStyle.valueOf(k); } catch (IllegalArgumentException e) { return d; }
    }
}
