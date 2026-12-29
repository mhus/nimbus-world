package de.mhus.nimbus.world.shared.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class DocumentTextTest {

    private static final String BOOK = "# Mill\nintro\n\n## Henrik\nmiller\n\n## Key\nlost\n";

    @Test
    void countsLinesWithoutPhantomLineAfterTrailingBreak() {
        assertThat(DocumentText.of("").lineCount()).isZero();
        assertThat(DocumentText.of(null).lineCount()).isZero();
        assertThat(DocumentText.of("a").lineCount()).isEqualTo(1);
        assertThat(DocumentText.of("a\nb\n").lineCount()).isEqualTo(2);
        assertThat(DocumentText.of("a\r\n\r\nb").lineCount()).isEqualTo(3);
    }

    @Test
    void outlineSkipsFrontMatterAndFences() {
        var text = DocumentText.of("---\n# no\n---\n# Yes ##\n````\n```\n# no\n````\n### C#\n#tag\n");

        assertThat(text.outline())
                .containsExactly(new DocumentText.Heading(4, 1, "Yes"), new DocumentText.Heading(9, 3, "C#"));
    }

    @Test
    void replaceRequiresUniqueText() {
        var text = DocumentText.of("a b a");

        assertThat(text.replace("b", "$1", false).body()).isEqualTo("a $1 a");
        assertThat(text.replace("a", "", true).body()).isEqualTo(" b ");
        assertThatThrownBy(() -> text.replace("a", "c", false)).hasMessageContaining("2 times");
        assertThatThrownBy(() -> text.replace("x", "c", false)).hasMessageContaining("not found");
        assertThatThrownBy(() -> text.replace("", "c", false)).hasMessageContaining("empty");
        assertThatThrownBy(() -> text.replace("a", "a", false)).hasMessageContaining("identical");
    }

    @Test
    void replaceLinesReplacesInsertsAndDeletes() {
        var text = DocumentText.of("1\n2\n3\n");

        assertThat(text.replaceLines(2, 2, "x\ny").body()).isEqualTo("1\nx\ny\n3\n");
        assertThat(text.replaceLines(2, 1, "x").body()).isEqualTo("1\nx\n2\n3\n");
        assertThat(text.replaceLines(2, 3, "").body()).isEqualTo("1\n");
        assertThat(text.replaceLines(4, 3, "4").body()).isEqualTo("1\n2\n3\n4\n");
        assertThatThrownBy(() -> text.replaceLines(3, 4, "x")).hasMessageContaining("toLine 4");
        assertThatThrownBy(() -> text.replaceLines(5, 4, "x")).hasMessageContaining("fromLine 5");
        assertThatThrownBy(() -> text.replaceLines(0, 0, "x")).hasMessageContaining("fromLine 0");
    }

    @Test
    void editsKeepLineBreakStyleAndMissingFinalBreak() {
        assertThat(DocumentText.of("1\r\n2").append("3\n4\n").body()).isEqualTo("1\r\n2\r\n3\r\n4");
        assertThat(DocumentText.of("1\n2").replaceLines(2, 2, "").body()).isEqualTo("1");
        assertThat(DocumentText.of("").append("a").body()).isEqualTo("a\n");
    }

    @Test
    void insertsIntoSection() {
        var text = DocumentText.of(BOOK);

        assertThat(text.insertIntoSection("Henrik", null, false, "old").body())
                .isEqualTo("# Mill\nintro\n\n## Henrik\nmiller\nold\n\n## Key\nlost\n");
        assertThat(text.insertIntoSection("Henrik", 2, true, "first").body()).contains("## Henrik\nfirst\nmiller\n");
        assertThat(text.insertIntoSection("Mill", null, false, "end").body()).endsWith("lost\nend\n");
        assertThatThrownBy(() -> text.insertIntoSection("Nobody", null, false, "x"))
                .hasMessageContaining("not found");
        assertThatThrownBy(() -> DocumentText.of("# A\n## A\n").insertIntoSection("A", null, false, "x"))
                .hasMessageContaining("1 (level 1)")
                .hasMessageContaining("2 (level 2)");
    }

    @Test
    void insertsIntoEmptySection() {
        assertThat(DocumentText.of("# A\n\n# B\n")
                        .insertIntoSection("A", null, false, "x")
                        .body())
                .isEqualTo("# A\nx\n\n# B\n");
    }

    @Test
    void hashChangesWithContent() {
        assertThat(DocumentText.of("a").hash())
                .hasSize(16)
                .isEqualTo(DocumentText.of("a").hash())
                .isNotEqualTo(DocumentText.of("a\n").hash());
    }

    @Test
    void parsesPath() {
        assertThat(DocumentPath.parse(" lore/mill/henrik ")).isEqualTo(new DocumentPath("lore", "mill/henrik"));
        assertThatThrownBy(() -> DocumentPath.parse("lore")).hasMessageContaining("collection/name");
        assertThatThrownBy(() -> DocumentPath.parse("lore//x")).hasMessageContaining("empty segment");
        assertThatThrownBy(() -> DocumentPath.parse(null)).isInstanceOf(IllegalArgumentException.class);
    }
}
