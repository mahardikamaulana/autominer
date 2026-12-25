package com.xeraphire.autominer;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Finds mistakes in the language files that would make the game ignore a line or show it wrong. Missing lines are fine,
 * the game shows those in English. Uses only the JDK, so GitHub can run it without the game:
 * java src/test/java/com/xeraphire/autominer/TranslationCheck.java
 */
public class TranslationCheck {
    static final Path LOCALE = Path.of("src/main/resources/locale");
    static final Path DEFINITIONS = Path.of("src/main/java/com/xeraphire/autominer/AutoMinerDefinition.java");
    static final Set<String> LANGUAGES = Set.of("en", "zh-CN", "zh-TW", "ru", "pt-BR", "es", "de", "pl", "cs", "tr", "ja", "fr",
            "uk", "da", "se", "no", "hu", "it", "kr", "th", "vi", "id", "lt", "nl", "fi", "hr", "ca", "ar", "bg");
    private static final Pattern PLACEHOLDER = Pattern.compile("<[^>]*>");

    record Problem(Path file, int line, String text) {
    }

    public static void main(String[] args) throws IOException {
        List<Problem> problems = check(LOCALE, minerIDs(DEFINITIONS));
        for (Problem problem : problems) {
            // GitHub shows this next to the line in the pull request
            System.out.println("::error file=" + problem.file + ",line=" + problem.line + "::" + problem.text);
        }
        System.out.println(problems.isEmpty() ? "All language files are fine." : problems.size() + " problem(s) found.");
        System.exit(problems.isEmpty() ? 0 : 1);
    }

    static Set<String> minerIDs(Path definitions) throws IOException {
        Set<String> ids = new HashSet<>();
        Matcher matcher = Pattern.compile("(?:new AutoMinerDefinition|wood)\\(\"(\\w+)\"").matcher(Files.readString(definitions));
        while (matcher.find()) {
            ids.add(matcher.group(1));
        }
        return ids;
    }

    static List<Problem> check(Path folder, Set<String> minerIDs) throws IOException {
        List<Problem> problems = new ArrayList<>();
        Map<String, String> english = read(folder.resolve("en.lang"), problems, null, minerIDs);
        List<Path> files;
        try (Stream<Path> list = Files.list(folder)) {
            files = list.filter(file -> !file.getFileName().toString().startsWith(".")).sorted().toList();
        }
        for (Path file : files) {
            String name = file.getFileName().toString();
            if (!name.endsWith(".lang") || !LANGUAGES.contains(name.substring(0, name.length() - 5))) {
                problems.add(new Problem(file, 1, "The game has no language file called \"" + name + "\". Use a file name from TRANSLATING.md, such as fr.lang"));
            } else if (!name.equals("en.lang")) {
                read(file, problems, english, minerIDs);
            }
        }
        return problems;
    }

    // Reads a file the way the game does. English is null while reading the English file itself
    private static Map<String, String> read(Path file, List<Problem> problems, Map<String, String> english, Set<String> minerIDs) throws IOException {
        Map<String, String> found = new LinkedHashMap<>();
        String content;
        try {
            content = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(Files.readAllBytes(file))).toString();
        } catch (CharacterCodingException e) {
            problems.add(new Problem(file, 1, "Save this file as UTF-8"));
            return found;
        }
        if (content.startsWith("\uFEFF")) {
            problems.add(new Problem(file, 1, "Save this file as UTF-8 without BOM, or the game skips the first line"));
            content = content.substring(1);
        }
        String category = "";
        int number = 0;
        for (String line : content.split("\r\n|\r|\n", -1)) {
            ++number;
            if (line.isBlank() || line.startsWith("//")) {
                continue;
            }
            if (line.startsWith("[") && line.contains("]")) {
                category = line.substring(1, line.indexOf(']'));
                continue;
            }
            int equals = line.indexOf('=');
            if (equals == -1) {
                problems.add(new Problem(file, number, "This line has no \"=\", so the game ignores it: " + line));
                continue;
            }
            String key = category + "." + line.substring(0, equals);
            String text = line.substring(equals + 1);
            boolean minerName = category.equals("object") && minerIDs.contains(line.substring(0, equals));
            if (english != null && !english.containsKey(key) && !minerName) {
                problems.add(new Problem(file, number, "\"" + line.substring(0, equals) + "\" under [" + category + "] is not used by the mod. Keep the part before \"=\" and the [headings] as in en.lang"));
                continue;
            }
            if (text.isBlank()) {
                problems.add(new Problem(file, number, "The translation is empty. Delete the line to show English instead"));
            } else if (minerName && !placeholders(text).isEmpty()) {
                problems.add(new Problem(file, number, "A full miner name can't contain <...>"));
            } else if (english != null && !minerName && !placeholders(text).equals(placeholders(english.get(key)))) {
                Set<String> expected = placeholders(english.get(key));
                problems.add(new Problem(file, number, expected.isEmpty() ? "Remove the <...>, the English text has none"
                        : "Keep " + String.join(" and ", expected) + " exactly as in the English text"));
            }
            if (found.put(key, text) != null) {
                problems.add(new Problem(file, number, "\"" + line.substring(0, equals) + "\" is in this file twice"));
            }
        }
        return found;
    }

    private static Set<String> placeholders(String text) {
        Set<String> found = new HashSet<>();
        Matcher matcher = PLACEHOLDER.matcher(text);
        while (matcher.find()) {
            found.add(matcher.group());
        }
        return found;
    }
}
