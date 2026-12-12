package com.neoalive.tacz_sewv.debug;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

import net.minecraftforge.fml.loading.FMLPaths;

/**
 * Throwaway play log for {@code /sewv debug audio}. One row each time a crew clip is actually
 * played, so a fight shows which pools the speaker keeps hitting.
 */
public final class AudioSample {

    public static volatile boolean on;

    private static BufferedWriter out;
    private static Path path;
    private static int rows;

    private AudioSample() {}

    /** Opens or closes {@code logs/sewv-audio.csv}. Returns the file. */
    public static synchronized Path toggle() throws IOException {
        if (on) {
            on = false;
            close();
            return path;
        }
        Path logs = FMLPaths.getOrCreateGameRelativePath(Path.of("logs"));
        path = logs.resolve("sewv-audio.csv").toAbsolutePath().normalize();
        boolean fresh = !Files.exists(path) || Files.size(path) == 0;
        out = Files.newBufferedWriter(path, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        if (fresh) {
            out.write("time,hull,line,pool,clip,pool_size");
            out.newLine();
            out.flush();
        }
        rows = 0;
        on = true;
        return path;
    }

    public static synchronized int rows() {
        return rows;
    }

    /** {@code clip} is 0-based, the same index {@code SoundPool.draw} returns. */
    public static void note(long time, int hull, String line, String pool, int clip, int poolSize) {
        if (!on) return;
        synchronized (AudioSample.class) {
            if (!on || out == null) return;
            try {
                out.write(Long.toString(time));
                out.write(',');
                out.write(Integer.toString(hull));
                out.write(',');
                out.write(line);
                out.write(',');
                out.write(pool);
                out.write(',');
                out.write(Integer.toString(clip + 1));
                out.write(',');
                out.write(Integer.toString(poolSize));
                out.newLine();
                out.flush();
                rows++;
            } catch (IOException e) {
                on = false;
                close();
            }
        }
    }

    private static void close() {
        if (out == null) return;
        try {
            out.close();
        } catch (IOException ignored) {
            // The rows already flushed are the sample.
        }
        out = null;
    }
}
