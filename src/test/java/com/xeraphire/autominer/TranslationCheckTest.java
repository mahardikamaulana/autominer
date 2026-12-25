package com.xeraphire.autominer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

public class TranslationCheckTest {
    private static final Set<String> MINERS = Set.of("autominerstone");

    @TempDir
    Path folder;

    @Test
    public void shippedLanguageFilesAreFine() throws IOException {
        assertEquals(List.of(), TranslationCheck.check(TranslationCheck.LOCALE, TranslationCheck.minerIDs(TranslationCheck.DEFINITIONS)));
    }

    @Test
    public void knowsEveryMiner() throws IOException {
        Set<String> expected = Arrays.stream(AutoMinerDefinition.DEFINITIONS).map(def -> def.stringID).collect(Collectors.toSet());
        assertEquals(expected, TranslationCheck.minerIDs(TranslationCheck.DEFINITIONS));
    }

    @Test
    public void acceptsUnfinishedFilesWindowsLinesAndFullMinerNames() throws IOException {
        assertEquals(List.of(), this.check("fr.lang", "// Merci\r\n[object]\r\nautominername=Mineur : <item>\r\nautominerstone=Mineur de pierre\r\n"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "fr.lang | [object]~autominername=Mineur | Keep <item>",
            "fr.lang | [object]~autominername=Mineur <objet> | Keep <item>",
            "fr.lang | [object]~autominername= | empty",
            "fr.lang | [object]~autominerstome=Mineur | not used",
            "fr.lang | [itemtooltip]~autominername=<item> | not used",
            "fr.lang | [object]~autominername <item> | no \"=\"",
            "fr.lang | [object]~autominerstone=<item> | can't contain",
            "fr.lang | [object]~autominername=<item>~autominername=<item> | twice",
            "ko.lang | [object]~autominername=<item> | no language file",
            "fr.lang.txt | [object]~autominername=<item> | no language file"
    })
    public void reportsMistakes(String name, String content, String expected) throws IOException {
        List<TranslationCheck.Problem> problems = this.check(name, content.replace("~", "\n"));
        assertEquals(1, problems.size(), problems.toString());
        assertTrue(problems.get(0).text().contains(expected), problems.toString());
    }

    @Test
    public void reportsWrongEncodings() throws IOException {
        this.check("fr.lang", "\uFEFF[object]\nautominername=<item>\n");
        Files.write(this.folder.resolve("de.lang"), "[object]\nautominername=<item> für\n".getBytes(StandardCharsets.ISO_8859_1));
        List<TranslationCheck.Problem> problems = TranslationCheck.check(this.folder, MINERS);
        assertEquals(2, problems.size(), problems.toString());
        assertTrue(problems.stream().allMatch(problem -> problem.text().contains("UTF-8")), problems.toString());
    }

    private List<TranslationCheck.Problem> check(String name, String content) throws IOException {
        Files.writeString(this.folder.resolve("en.lang"), "[object]\nautominername=<item> Auto Miner\n\n[itemtooltip]\nautotip=Tip\n");
        Files.writeString(this.folder.resolve(name), content);
        return TranslationCheck.check(this.folder, MINERS);
    }
}
