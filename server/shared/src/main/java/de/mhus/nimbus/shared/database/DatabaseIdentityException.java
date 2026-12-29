package de.mhus.nimbus.shared.database;

/** The database belongs to another application. */
public class DatabaseIdentityException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public DatabaseIdentityException(String message) {
        super(message);
    }
}
