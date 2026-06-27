package com.dorfinkelstein.mcradio.events;

import com.dorfinkelstein.mcradio.MCRadio;
import com.dorfinkelstein.mcradio.audio.CustomAudioPlayer;
import com.dorfinkelstein.mcradio.client.gui.RadioScreen;
import com.dorfinkelstein.mcradio.music.RadioMusicManager;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundSource;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.sound.PlaySoundEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid = MCRadio.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public class ForgeEventHandler {

    @SubscribeEvent
    public static void onPlaySound(PlaySoundEvent event) {
        if (event.getSound() == null) return;
        if (event.getSound().getSource() != SoundSource.MUSIC) return;

        RadioMusicManager mgr = RadioMusicManager.INSTANCE;

        // Never block the sound we are intentionally starting right now
        if (mgr.isAllowingOwnPlay()) return;

        // If the radio is actively playing something, suppress ALL other music
        // so the game's MusicManager can't start tracks on top of us
        if (mgr.isActivelyPlaying()) {
            event.setSound(null);
            return;
        }

        // Radio is idle — only suppress tracks the user specifically disabled
        ResourceLocation loc = event.getSound().getLocation();
        if (mgr.isBlocked(loc)) {
            event.setSound(null);
        }
    }

    @SubscribeEvent
    public static void onKeyInput(InputEvent.Key event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen != null) return;
        if (MCRadio.KEY_OPEN_RADIO.consumeClick()) {
            mc.setScreen(new RadioScreen());
        }
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        if (CustomAudioPlayer.INSTANCE.isPlaying()) {
            CustomAudioPlayer.INSTANCE.syncVolume();
        }
    }
}
