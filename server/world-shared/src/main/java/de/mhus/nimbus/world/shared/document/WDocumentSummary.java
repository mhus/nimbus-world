package de.mhus.nimbus.world.shared.document;

import java.time.Instant;

/**
 * Listing row of a document, read without loading its content. {@code readOnly}
 * is null for documents stored before the field existed.
 */
public record WDocumentSummary(
        String documentId,
        String collection,
        String name,
        String title,
        String type,
        String format,
        String language,
        String summary,
        Boolean readOnly,
        long contentLength,
        Instant updatedAt) {}
