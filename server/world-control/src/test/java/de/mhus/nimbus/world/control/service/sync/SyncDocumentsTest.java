package de.mhus.nimbus.world.control.service.sync;

import static org.assertj.core.api.Assertions.assertThat;

import de.mhus.nimbus.world.control.config.YamlMapperConfig;
import java.nio.file.Path;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SyncDocumentsTest {

    @TempDir
    Path dir;

    private final SyncDocuments documents =
            new SyncDocuments(new YamlMapperConfig().syncYamlMapper(), new DocumentTransformer());

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                " ",
                "0",
                "007",
                "-1",
                "+7",
                "1.10",
                ".5",
                "1.",
                "1e5",
                "1.0E-5",
                "1_000",
                "0x1F",
                "0b11",
                "0o17",
                "12:30",
                "12:30:45",
                "190:20:30",
                "true",
                "No",
                "null",
                "~",
                ".inf",
                "-.INF",
                ".nan",
                "2026-01-02",
                "2026-01-02T03:04:05Z",
                "a: b",
                "a #b",
                "# x",
                "- x",
                "-",
                "? x",
                "key:",
                "[x",
                "{x",
                "!x",
                "&x",
                "*x",
                "|",
                ">",
                "@x",
                "%x",
                "`x",
                "'q'",
                "\"q\"",
                "it's",
                "a\nb",
                "a\n",
                "a\n\n",
                "\na",
                " a\nb",
                "a \nb",
                "a\r\nb",
                "\n",
                "\ta",
                "a\tb",
                "a ",
                " a",
                "äöü €",
                "😀",
                "back\\slash",
                "---",
                "...",
                "<<",
                "=",
                ","
            })
    void textsStayTheSame(String text) throws Exception {
        Path file = dir.resolve("test.yaml");

        documents.write(file, new Document("value", text).append(text, 1));

        assertThat(documents.read(file)).containsEntry("value", text).containsEntry(text, 1);
    }

    @ParameterizedTest
    @ValueSource(doubles = {0, 1, -1.5, 0.1, 1.0E-5, 1.23456789012345E15, 1.0E20, 3.3333333333333335})
    void numbersStayTheSame(double number) throws Exception {
        Path file = dir.resolve("test.yaml");

        documents.write(file, new Document("value", number).append("size", 5_000_000_000L));

        assertThat(documents.read(file)).containsEntry("value", number).containsEntry("size", 5_000_000_000L);
    }

    @Test
    void largeDocumentsAreReadable() throws Exception {
        Path file = dir.resolve("test.yaml");
        Document large = new Document("value", "x".repeat(4_000_000));

        documents.write(file, large);

        assertThat(documents.read(file)).isEqualTo(large);
    }
}
