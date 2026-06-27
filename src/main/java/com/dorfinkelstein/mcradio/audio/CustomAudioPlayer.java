package com.dorfinkelstein.mcradio.audio;

import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.sounds.SoundSource;
import org.slf4j.Logger;

import javax.sound.sampled.*;
import java.io.*;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

public class CustomAudioPlayer {
    private static final Logger LOGGER = LogUtils.getLogger();
    public static final CustomAudioPlayer INSTANCE = new CustomAudioPlayer();

    private Thread playbackThread;
    private volatile boolean stopped = false;
    private volatile float volume = 1.0f;
    private volatile SourceDataLine activeLine;
    private volatile String currentFile;
    public volatile String lastError = null;

    private static volatile ClassLoader jlayerLoader = null;

    private CustomAudioPlayer() {}

    public void play(String filePath) {
        stop();
        lastError = null;
        currentFile = filePath;
        stopped = false;
        playbackThread = new Thread(() -> {
            try {
                if (filePath.toLowerCase().endsWith(".mp3")) {
                    playMp3(filePath);
                } else {
                    playWav(filePath);
                }
            } catch (Throwable e) {
                if (!stopped) {
                    String msg = e.getClass().getSimpleName() + ": " + e.getMessage();
                    lastError = msg;
                    LOGGER.error("MCRadio audio error for {}: {}", filePath, msg, e);
                }
            }
        }, "MCRadio-Playback");
        playbackThread.setDaemon(true);
        playbackThread.start();
    }

    public void stop() {
        stopped = true;
        currentFile = null;
        lastError = null;
        SourceDataLine line = activeLine;
        activeLine = null;
        if (line != null) {
            line.stop();
            line.flush();
            line.close();
        }
        Thread t = playbackThread;
        playbackThread = null;
        if (t != null) {
            t.interrupt();
            try { t.join(200); } catch (InterruptedException ignored) {}
        }
    }

    public boolean isPlaying() {
        return playbackThread != null && playbackThread.isAlive();
    }

    public String getCurrentFile() { return currentFile; }

    public void syncVolume() {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null) {
            volume = mc.options.getSoundSourceVolume(SoundSource.MUSIC);
            applyVolume();
        }
    }

    public void setVolume(float v) {
        volume = v;
        applyVolume();
    }

    private void applyVolume() {
        SourceDataLine line = activeLine;
        if (line != null && line.isOpen() && line.isControlSupported(FloatControl.Type.MASTER_GAIN)) {
            FloatControl gain = (FloatControl) line.getControl(FloatControl.Type.MASTER_GAIN);
            float safeVol = Math.max(0.0001f, volume);
            float dB = (float) (20.0 * Math.log10(safeVol));
            dB = Math.max(gain.getMinimum(), Math.min(gain.getMaximum(), dB));
            gain.setValue(dB);
        }
    }

    // ── WAV ─────────────────────────────────────────────────────────────────

    private void playWav(String filePath) throws Exception {
        try (AudioInputStream raw = AudioSystem.getAudioInputStream(new File(filePath))) {
            AudioFormat base = raw.getFormat();
            AudioFormat pcm = new AudioFormat(AudioFormat.Encoding.PCM_SIGNED,
                    base.getSampleRate(), 16, base.getChannels(),
                    base.getChannels() * 2, base.getSampleRate(), false);
            try (AudioInputStream decoded = AudioSystem.getAudioInputStream(pcm, raw)) {
                playPcmStream(decoded, pcm);
            }
        }
    }

    private void playPcmStream(AudioInputStream stream, AudioFormat format) throws Exception {
        DataLine.Info info = new DataLine.Info(SourceDataLine.class, format);
        SourceDataLine line = (SourceDataLine) AudioSystem.getLine(info);
        line.open(format);
        activeLine = line;
        applyVolume();
        line.start();

        byte[] buf = new byte[4096];
        int read;
        while (!stopped && !Thread.currentThread().isInterrupted() && (read = stream.read(buf)) != -1) {
            line.write(buf, 0, read);
        }
        if (!stopped) {
            line.drain();
            line.close();
            activeLine = null;
        }
    }

    // ── MP3 via reflection (jlayer loaded dynamically) ──────────────────────

    private void playMp3(String filePath) throws Exception {
        ClassLoader cl = resolveJlayerLoader();

        Class<?> bitstreamClass    = cl.loadClass("javazoom.jl.decoder.Bitstream");
        Class<?> decoderClass      = cl.loadClass("javazoom.jl.decoder.Decoder");
        Class<?> headerClass       = cl.loadClass("javazoom.jl.decoder.Header");
        Class<?> sampleBufferClass = cl.loadClass("javazoom.jl.decoder.SampleBuffer");

        Method readFrame      = bitstreamClass.getMethod("readFrame");
        Method decodeFrame    = decoderClass.getMethod("decodeFrame", headerClass, bitstreamClass);
        Method closeFrame     = bitstreamClass.getMethod("closeFrame");
        Method closeBitstream = bitstreamClass.getMethod("close");
        Method getBuffer      = sampleBufferClass.getMethod("getBuffer");
        Method getBufferLen   = sampleBufferClass.getMethod("getBufferLength");
        Method getChannels    = sampleBufferClass.getMethod("getChannelCount");
        Method frequency      = headerClass.getMethod("frequency");

        try (FileInputStream fis = new FileInputStream(filePath)) {
            Object bitstream = bitstreamClass.getConstructor(InputStream.class).newInstance(fis);
            Object decoder   = decoderClass.getConstructor().newInstance();
            SourceDataLine line = null;

            try {
                while (!stopped && !Thread.currentThread().isInterrupted()) {
                    Object header = readFrame.invoke(bitstream);
                    if (header == null) break;

                    Object output = decodeFrame.invoke(decoder, header, bitstream);
                    closeFrame.invoke(bitstream);

                    if (line == null) {
                        int ch   = (int) getChannels.invoke(output);
                        int rate = (int) frequency.invoke(header);
                        AudioFormat fmt = new AudioFormat(AudioFormat.Encoding.PCM_SIGNED,
                                rate, 16, ch, ch * 2, rate, false);
                        line = (SourceDataLine) AudioSystem.getLine(new DataLine.Info(SourceDataLine.class, fmt));
                        line.open(fmt);
                        activeLine = line;
                        applyVolume();
                        line.start();
                    }

                    short[] shorts = (short[]) getBuffer.invoke(output);
                    int len        = (int) getBufferLen.invoke(output);
                    byte[] bytes   = new byte[len * 2];
                    for (int i = 0; i < len; i++) {
                        bytes[i * 2]     = (byte) (shorts[i] & 0xFF);
                        bytes[i * 2 + 1] = (byte) ((shorts[i] >> 8) & 0xFF);
                    }
                    line.write(bytes, 0, bytes.length);
                }
            } finally {
                if (line != null && !stopped) {
                    line.drain();
                    line.close();
                    activeLine = null;
                }
                closeBitstream.invoke(bitstream);
            }
        }
    }

    /**
     * Resolves a ClassLoader that can see jlayer classes, trying three strategies:
     * 1. Our own mod classloader (works in production where jlayer is shaded in)
     * 2. The JVM system classloader (fallback)
     * 3. URLClassLoader pointing at the jlayer.jar bundled as a resource
     *    (works in development mode via gradlew runClient)
     */
    private static ClassLoader resolveJlayerLoader() throws Exception {
        if (jlayerLoader != null) return jlayerLoader;

        // Strategy 1: mod classloader (would find jlayer if shaded — kept as fast path)
        try {
            CustomAudioPlayer.class.getClassLoader().loadClass("javazoom.jl.decoder.Bitstream");
            jlayerLoader = CustomAudioPlayer.class.getClassLoader();
            LOGGER.info("MCRadio: jlayer found in mod classloader");
            return jlayerLoader;
        } catch (ClassNotFoundException ignored) {}

        // Strategy 2: thread context classloader — this is where Forge JarInJar GAMELIBRARYs
        // live, so another mod's embedded jlayer (e.g. zmedievalmusic) is reused here for free
        try {
            ClassLoader ctx = Thread.currentThread().getContextClassLoader();
            if (ctx != null) {
                ctx.loadClass("javazoom.jl.decoder.Bitstream");
                jlayerLoader = ctx;
                LOGGER.info("MCRadio: jlayer found in thread context classloader");
                return jlayerLoader;
            }
        } catch (ClassNotFoundException ignored) {}

        // Strategy 3: JVM system classloader
        try {
            ClassLoader sys = ClassLoader.getSystemClassLoader();
            sys.loadClass("javazoom.jl.decoder.Bitstream");
            jlayerLoader = sys;
            LOGGER.info("MCRadio: jlayer found in system classloader");
            return jlayerLoader;
        } catch (ClassNotFoundException ignored) {}

        // Strategy 4: bundled resource (dev mode + production fallback).
        // Named .bin to avoid Forge's JarInJar scanner picking it up as an embedded library.
        URL resource = CustomAudioPlayer.class.getResource("/assets/mcradio/jlayer.bin");
        if (resource != null) {
            URL jarUrl;
            if ("file".equals(resource.getProtocol())) {
                jarUrl = resource; // already a plain file, use directly
            } else {
                // Nested inside a jar — extract to a temp file first
                Path tmp = Files.createTempFile("mcradio-jlayer-", ".jar");
                tmp.toFile().deleteOnExit();
                try (InputStream in = resource.openStream()) {
                    Files.copy(in, tmp, StandardCopyOption.REPLACE_EXISTING);
                }
                jarUrl = tmp.toUri().toURL();
            }
            URLClassLoader ucl = new URLClassLoader(new URL[]{jarUrl},
                    CustomAudioPlayer.class.getClassLoader());
            ucl.loadClass("javazoom.jl.decoder.Bitstream"); // verify it loaded
            jlayerLoader = ucl;
            LOGGER.info("MCRadio: jlayer loaded from bundled .bin resource");
            return jlayerLoader;
        }

        throw new RuntimeException(
                "MP3 decoder (jlayer) could not be found. Use .wav files instead.");
    }
}
