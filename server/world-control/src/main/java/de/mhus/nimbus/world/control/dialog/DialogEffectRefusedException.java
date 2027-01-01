package de.mhus.nimbus.world.control.dialog;

/** An effect is not possible, e.g. because the player does not have the item. The effects after it must not follow. */
public class DialogEffectRefusedException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public DialogEffectRefusedException(String message) {
        super(message);
    }

    public DialogEffectRefusedException(String message, Throwable cause) {
        super(message, cause);
    }
}
