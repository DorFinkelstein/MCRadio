package com.dorfinkelstein.mcradio.music;

import com.dorfinkelstein.mcradio.audio.CustomAudioPlayer;
import com.google.gson.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import org.slf4j.Logger;
import com.mojang.logging.LogUtils;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;

public class RadioMusicManager {
    private static final Logger LOGGER = LogUtils.getLogger();
    public static final RadioMusicManager INSTANCE = new RadioMusicManager();

    // CopyOnWriteArrayList: render thread iterates constantly, GLFW drop callback writes rarely
    private final List<MusicEntry> entries = new CopyOnWriteArrayList<>();
    private volatile String playingVanillaId = null;
    private volatile SoundInstance playingInstance = null;
    // Set while we are the ones starting a sound so PlaySoundEvent doesn't block our own call
    private volatile boolean allowingOwnPlay = false;
    private Path saveFile;

    private RadioMusicManager() {}

    public void init(Path gameDir) {
        Path radioDir = gameDir.resolve("mcradio");
        try {
            Files.createDirectories(radioDir);
        } catch (IOException e) {
            LOGGER.error("Failed to create mcradio directory", e);
        }
        saveFile = radioDir.resolve("data.json");
        loadVanillaEntries();
        loadSaved();
    }

    private void loadVanillaEntries() {
        // Friendly display names for well-known vanilla music (keyed by full "namespace:path")
        Map<String, String> friendlyNames = new LinkedHashMap<>();
        friendlyNames.put("minecraft:music.menu",                  "Main Menu");
        friendlyNames.put("minecraft:music.creative",              "Creative Mode");
        friendlyNames.put("minecraft:music.game",                  "Overworld");
        friendlyNames.put("minecraft:music.game.creative",         "Creative (In-game)");
        friendlyNames.put("minecraft:music.game.end",              "The End");
        friendlyNames.put("minecraft:music.game.nether_wastes",    "Nether Wastes");
        friendlyNames.put("minecraft:music.game.basalt_deltas",    "Basalt Deltas");
        friendlyNames.put("minecraft:music.game.crimson_forest",   "Crimson Forest");
        friendlyNames.put("minecraft:music.game.warped_forest",    "Warped Forest");
        friendlyNames.put("minecraft:music.game.soul_sand_valley", "Soul Sand Valley");
        friendlyNames.put("minecraft:music.game.underwater",       "Underwater");
        friendlyNames.put("minecraft:music.game.deep_dark",        "Deep Dark");
        friendlyNames.put("minecraft:music.credits",               "End Credits");
        friendlyNames.put("minecraft:music.dragon",                "Ender Dragon");
        friendlyNames.put("minecraft:music.end.boss",              "End Boss");
        friendlyNames.put("minecraft:music.under_water",           "Underwater (alt)");

        // Add known vanilla entries first (preserving friendly order)
        Set<String> knownIds = new LinkedHashSet<>(friendlyNames.keySet());
        for (Map.Entry<String, String> e : friendlyNames.entrySet()) {
            @SuppressWarnings("deprecation")
            ResourceLocation rl = new ResourceLocation(e.getKey());
            if (BuiltInRegistries.SOUND_EVENT.containsKey(rl)) {
                entries.add(MusicEntry.vanilla(rl, e.getValue()));
            }
        }

        // Scan ALL namespaces for music.* sound events (picks up other mods' music)
        for (ResourceLocation key : BuiltInRegistries.SOUND_EVENT.keySet()) {
            if (!key.getPath().startsWith("music.")) continue;
            if (knownIds.contains(key.toString())) continue;
            // Avoid duplicates if somehow already added
            if (entries.stream().anyMatch(e -> e.getId().equals(key.toString()))) continue;
            entries.add(MusicEntry.vanilla(key, generateDisplayName(key)));
        }
    }

    private static String generateDisplayName(ResourceLocation rl) {
        String path = rl.getPath().substring("music.".length()); // strip "music." prefix
        path = path.replace("_", " ").replace(".", " / ");
        String name = path.isEmpty() ? rl.getPath()
                : Character.toUpperCase(path.charAt(0)) + path.substring(1);
        // Prefix with namespace for non-minecraft mods so the user knows the source
        if (!"minecraft".equals(rl.getNamespace())) {
            name = "[" + rl.getNamespace() + "] " + name;
        }
        return name;
    }

    private void loadSaved() {
        if (saveFile == null || !Files.exists(saveFile)) return;
        try (Reader r = new InputStreamReader(new FileInputStream(saveFile.toFile()), StandardCharsets.UTF_8)) {
            JsonObject root = JsonParser.parseReader(r).getAsJsonObject();

            // Restore enabled states for vanilla entries
            JsonObject states = root.getAsJsonObject("enabled");
            if (states != null) {
                for (MusicEntry e : entries) {
                    if (e.isCustom()) continue;
                    String key = resolveKey(states, e.getId());
                    if (key != null) e.setEnabled(states.get(key).getAsBoolean());
                }
            }

            // Restore display name overrides
            JsonObject names = root.getAsJsonObject("displayNames");
            if (names != null) {
                for (MusicEntry e : entries) {
                    if (e.isCustom()) continue;
                    String key = resolveKey(names, e.getId());
                    if (key != null) e.setDisplayName(names.get(key).getAsString());
                }
            }

            // Restore custom entries
            JsonArray customs = root.getAsJsonArray("custom");
            if (customs != null) {
                for (JsonElement el : customs) {
                    JsonObject obj = el.getAsJsonObject();
                    String path = obj.get("filePath").getAsString();
                    String name = obj.get("displayName").getAsString();
                    boolean enabled = obj.has("enabled") && obj.get("enabled").getAsBoolean();
                    if (new File(path).exists()
                            && entries.stream().noneMatch(e -> path.equals(e.getFilePath()))) {
                        MusicEntry ce = MusicEntry.custom(path, name);
                        ce.setEnabled(enabled);
                        entries.add(ce);
                    }
                }
            }
        } catch (Exception e) {
            LOGGER.error("Failed to load MCRadio data", e);
        }
    }

    /**
     * Finds the JSON key for an entry id in a JsonObject.
     * Supports both the current format ("minecraft:music.game") and old saves
     * that stored only the path portion ("music.game") for minecraft sounds.
     */
    private static String resolveKey(JsonObject obj, String fullId) {
        if (obj.has(fullId)) return fullId;
        // Migration: old saves stored just the path for minecraft namespace
        int colon = fullId.indexOf(':');
        if (colon >= 0) {
            String pathOnly = fullId.substring(colon + 1);
            if (obj.has(pathOnly)) return pathOnly;
        }
        return null;
    }

    public void save() {
        if (saveFile == null) return;
        try (Writer w = new OutputStreamWriter(new FileOutputStream(saveFile.toFile()), StandardCharsets.UTF_8)) {
            JsonObject root = new JsonObject();
            JsonObject states = new JsonObject();
            JsonObject names = new JsonObject();
            JsonArray customs = new JsonArray();

            for (MusicEntry e : entries) {
                if (e.isCustom()) {
                    JsonObject obj = new JsonObject();
                    obj.addProperty("filePath", e.getFilePath());
                    obj.addProperty("displayName", e.getDisplayName());
                    obj.addProperty("enabled", e.isEnabled());
                    customs.add(obj);
                } else {
                    // Use full "namespace:path" as key
                    states.addProperty(e.getId(), e.isEnabled());
                    names.addProperty(e.getId(), e.getDisplayName());
                }
            }

            root.add("enabled", states);
            root.add("displayNames", names);
            root.add("custom", customs);

            new GsonBuilder().setPrettyPrinting().create().toJson(root, w);
        } catch (IOException e) {
            LOGGER.error("Failed to save MCRadio data", e);
        }
    }

    public List<MusicEntry> getEntries() { return entries; }

    public boolean isBlocked(ResourceLocation soundLocation) {
        String fullId = soundLocation.toString(); // "namespace:path"
        for (MusicEntry e : entries) {
            if (!e.isCustom() && e.getId().equals(fullId) && !e.isEnabled()) return true;
        }
        return false;
    }

    @SuppressWarnings("deprecation")
    public void playVanilla(MusicEntry entry) {
        stopAll();
        Minecraft mc = Minecraft.getInstance();
        ResourceLocation rl = new ResourceLocation(entry.getId());
        SoundEvent event = BuiltInRegistries.SOUND_EVENT.get(rl);
        if (event == null) {
            LOGGER.warn("MCRadio: sound event not found: {}", entry.getId());
            return;
        }
        SimpleSoundInstance instance = SimpleSoundInstance.forMusic(event);
        playingVanillaId = entry.getId();
        playingInstance = instance;
        mc.getMusicManager().stopPlaying();
        allowingOwnPlay = true;
        mc.getSoundManager().play(instance);
        allowingOwnPlay = false;
    }

    public void playCustom(MusicEntry entry) {
        stopAll();
        CustomAudioPlayer.INSTANCE.play(entry.getFilePath());
    }

    public void stopAll() {
        CustomAudioPlayer.INSTANCE.stop();
        Minecraft mc = Minecraft.getInstance();
        if (mc != null) {
            mc.getMusicManager().stopPlaying();
            if (playingInstance != null) {
                mc.getSoundManager().stop(playingInstance);
            }
        }
        playingVanillaId = null;
        playingInstance = null;
    }

    public boolean isActivelyPlaying() {
        return playingVanillaId != null || CustomAudioPlayer.INSTANCE.isPlaying();
    }

    public boolean isAllowingOwnPlay() { return allowingOwnPlay; }
    public SoundInstance getPlayingInstance() { return playingInstance; }
    public String getPlayingVanillaId() { return playingVanillaId; }

    public void addCustomFile(File file) {
        String path = file.getAbsolutePath();
        if (entries.stream().anyMatch(e -> path.equals(e.getFilePath()))) return;
        String name = file.getName();
        if (name.lastIndexOf('.') > 0) name = name.substring(0, name.lastIndexOf('.'));
        MusicEntry entry = MusicEntry.custom(path, name);
        entry.setEnabled(true);
        entries.add(entry);
        save();
    }

    public void removeEntry(MusicEntry entry) {
        entries.remove(entry);
        if (entry.getFilePath() != null
                && entry.getFilePath().equals(CustomAudioPlayer.INSTANCE.getCurrentFile())) {
            CustomAudioPlayer.INSTANCE.stop();
        }
        save();
    }

    public boolean isPlayingCustom() { return CustomAudioPlayer.INSTANCE.isPlaying(); }
}
