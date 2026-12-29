package de.mhus.nimbus.world.shared.document;

/**
 * The document is not in the state the caller based the change on.
 */
public class DocumentConflictException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public DocumentConflictException(String message) {
        super(message);
    }
}
