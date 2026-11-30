package com.neoalive.tacz_sewv.compat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * Embeddium and EntityCulling are optional: only their hook classes may name their packages.
 * Every other class reaches them through the facades, which load nothing foreign without the mod.
 */
public final class RenderCompatSelfCheck {

    public static void main(String[] args) throws IOException {
        List<String> hits = new ArrayList<>();
        scan(hits, "/compat/embeddium/EmbeddiumHooks.java", "me.jellysquid.", "net.caffeinemc.", "org.embeddedt.");
        scan(hits, "/compat/entityculling/EntityCullingHooks.java", "dev.tr7zw.");
        if (!hits.isEmpty()) {
            throw new AssertionError("optional render mod named outside its hook class: " + hits);
        }
        System.out.println("RenderCompatSelfCheck OK");
    }

    private static void scan(List<String> hits, String allowed, String... packages) throws IOException {
        Path root = Path.of("src/main/java");
        if (!Files.isDirectory(root)) {
            throw new IllegalStateException("expected src/main/java relative to cwd, got " + Path.of("").toAbsolutePath());
        }
        try (Stream<Path> walk = Files.walk(root)) {
            walk.filter(p -> p.toString().endsWith(".java")).forEach(p -> {
                String unix = p.toString().replace('\\', '/');
                if (unix.endsWith(allowed)) return;
                try {
                    for (String line : Files.readString(p, StandardCharsets.UTF_8).split("\n")) {
                        String t = line.trim();
                        if (t.startsWith("//") || t.startsWith("*") || t.startsWith("/*")) continue;
                        for (String pkg : packages) {
                            if (t.contains(pkg)) {
                                hits.add(unix + " names " + pkg);
                                return;
                            }
                        }
                    }
                } catch (IOException e) {
                    throw new RuntimeException(e);
                }
            });
        }
    }

    private RenderCompatSelfCheck() {}
}
