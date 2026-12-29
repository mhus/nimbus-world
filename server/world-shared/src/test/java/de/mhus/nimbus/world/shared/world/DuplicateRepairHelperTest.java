package de.mhus.nimbus.world.shared.world;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Date;
import java.util.List;
import org.bson.Document;
import org.junit.jupiter.api.Test;

class DuplicateRepairHelperTest {

    private static Document document(String id, Object createdAt) {
        return new Document("_id", id).append("createdAt", createdAt);
    }

    private static Date date(String instant) {
        return Date.from(Instant.parse(instant));
    }

    @Test
    void newerDateWinsIndependentOfTheWeekday() {
        // Wednesday sorts after Tuesday as text
        Document older = document("older", date("2026-12-23T10:00:00Z"));
        Document newer = document("newer", date("2026-12-29T10:00:00Z"));

        assertThat(DuplicateRepairHelper.selectDocumentToKeep(List.of(older, newer)))
                .isSameAs(newer);
    }

    @Test
    void datesAndImportedStringsAreComparedByTime() {
        Document older = document("older", date("2025-01-01T10:00:00Z"));
        Document newer = document("newer", "2026-01-01T10:00:00Z");

        assertThat(DuplicateRepairHelper.selectDocumentToKeep(List.of(older, newer)))
                .isSameAs(newer);
    }

    @Test
    void documentWithoutReadableDateCountsAsOldest() {
        Document missing = new Document("_id", "missing");
        Document unreadable = document("unreadable", "yesterday");
        Document dated = document("dated", date("2025-01-01T10:00:00Z"));

        assertThat(DuplicateRepairHelper.selectDocumentToKeep(List.of(missing, unreadable, dated)))
                .isSameAs(dated);
    }
}
