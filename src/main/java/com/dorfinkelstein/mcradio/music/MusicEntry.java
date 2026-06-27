package com.dorfinkelstein.mcradio.music;

import net.minecraft.resources.ResourceLocation;

public class MusicEntry {
    // For vanilla entries: full "namespace:path" string (e.g. "minecraft:music.game")
    // For custom entries: "custom:<filePath>"
    private String id;
    private String displayName;
    private boolean enabled;
    private final boolean custom;
    private String filePath;

    public MusicEntry(String id, String displayName, boolean enabled, boolean custom, String filePath) {
        this.id = id;
        this.displayName = displayName;
        this.enabled = enabled;
        this.custom = custom;
        this.filePath = filePath;
    }

    /** Creates a vanilla (registry-backed) entry. The id is stored as the full RL string. */
    public static MusicEntry vanilla(ResourceLocation rl, String displayName) {
        return new MusicEntry(rl.toString(), displayName, true, false, null);
    }

    public static MusicEntry custom(String filePath, String displayName) {
        return new MusicEntry("custom:" + filePath, displayName, true, true, filePath);
    }

    /** Returns the full "namespace:path" id for vanilla entries, or "custom:<path>" for custom. */
    public String getId() { return id; }
    public String getDisplayName() { return displayName; }
    public void setDisplayName(String name) { this.displayName = name; }
    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public boolean isCustom() { return custom; }
    public String getFilePath() { return filePath; }

    /** Returns the ResourceLocation for vanilla entries, or null for custom entries. */
    @SuppressWarnings("deprecation")
    public ResourceLocation getSoundLocation() {
        if (custom) return null;
        return new ResourceLocation(id);
    }
}
