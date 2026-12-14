package com.neoalive.tacz_sewv.compat.ia;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Isolation rule for interactive_animation: {@code com.kltyton.*} may be named only by the IA-typed
 * classes under {@code compat/ia}, never by {@link IaCompat} (shared code loads it with IA absent).
 */
public final class IaSelfCheck {

    private static final Set<String> IA_FREE = Set.of("IaCompat.java", "IaClientCompat.java");

    public static void main(String[] args) throws IOException {
        Path root = Path.of("src/main/java");
        if (!Files.isDirectory(root)) {
            throw new IllegalStateException("expected src/main/java relative to cwd, got " + Path.of("").toAbsolutePath());
        }
        List<String> hits = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(root)) {
            walk.filter(p -> p.toString().endsWith(".java")).forEach(p -> {
                String unix = p.toString().replace('\\', '/');
                boolean iaPackage = unix.contains("/compat/ia/");
                if (iaPackage && !IA_FREE.contains(p.getFileName().toString())) return;
                try {
                    for (String line : Files.readString(p, StandardCharsets.UTF_8).split("\n")) {
                        String t = line.trim();
                        if (t.startsWith("//") || t.startsWith("*") || t.startsWith("/*")) continue;
                        // Reflection names the boarding mod's classes in strings; only code counts.
                        if (t.replaceAll("\"(\\\\.|[^\"\\\\])*\"", "\"\"").contains("com.kltyton.")) {
                            hits.add(unix);
                            break;
                        }
                    }
                } catch (IOException e) {
                    throw new RuntimeException(e);
                }
            });
        }
        if (!hits.isEmpty()) {
            throw new AssertionError("com.kltyton.* referenced where interactive_animation may be absent: " + hits);
        }
        System.out.println("IaSelfCheck OK");
    }
}
