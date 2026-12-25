package com.xeraphire.autominer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * The public and "new-renderer" builds of Necesse are both called 1.4.1 but don't ship the same classes. The compiler only
 * sees the installed build, so linking to a class the other one lacks shows up as a crash for players.
 */
public class GameBuildCompatibilityTest {
    private static final String[] MISSING_IN_PUBLIC_BUILD = {"necesse/gfx/gameTexture/GameImage", "it/unimi/dsi/fastutil/"};

    @Test
    public void modLinksOnlyToClassesInBothBuilds() throws Exception {
        Path root = Path.of(AutoMinerObject.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        List<Path> classes;
        try (Stream<Path> files = Files.walk(root.resolve("com/xeraphire"))) {
            classes = files.filter(file -> file.toString().endsWith(".class")).toList();
        }
        assertFalse(classes.isEmpty(), "No compiled mod classes in " + root);

        List<String> problems = new ArrayList<>();
        for (Path file : classes) {
            String constants = readConstants(file);
            for (String missing : MISSING_IN_PUBLIC_BUILD) {
                if (constants.contains(missing)) {
                    problems.add(root.relativize(file) + " links to " + missing);
                }
            }
        }
        assertEquals(List.of(), problems);
    }

    private static String readConstants(Path file) throws IOException {
        return new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1);
    }
}
