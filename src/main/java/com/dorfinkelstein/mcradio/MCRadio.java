package com.dorfinkelstein.mcradio;

import com.dorfinkelstein.mcradio.music.RadioMusicManager;
import com.mojang.logging.LogUtils;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;

@Mod(MCRadio.MODID)
public class MCRadio {
    public static final String MODID = "mcradio";
    private static final Logger LOGGER = LogUtils.getLogger();

    public static final KeyMapping KEY_OPEN_RADIO = new KeyMapping(
            "key.mcradio.open",
            GLFW.GLFW_KEY_P,
            "key.categories.mcradio"
    );

    public MCRadio(FMLJavaModLoadingContext context) {
        IEventBus modBus = context.getModEventBus();
        modBus.addListener(this::clientSetup);
        modBus.addListener(this::registerKeys);
    }

    private void clientSetup(FMLClientSetupEvent event) {
        event.enqueueWork(() -> {
            RadioMusicManager.INSTANCE.init(Minecraft.getInstance().gameDirectory.toPath());
            LOGGER.info("MCRadio initialized");
        });
    }

    private void registerKeys(RegisterKeyMappingsEvent event) {
        event.register(KEY_OPEN_RADIO);
    }
}
