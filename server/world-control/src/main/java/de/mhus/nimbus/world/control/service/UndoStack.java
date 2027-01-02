package de.mhus.nimbus.world.control.service;

import java.util.ArrayDeque;
import java.util.Deque;
import lombok.extern.slf4j.Slf4j;

/** Remembers how to undo the steps of a transfer, to take all of them back if a later one is not possible. */
@Slf4j
public class UndoStack {

    private final Deque<Runnable> steps = new ArrayDeque<>();

    /** Remember how to undo the step that was just done. */
    public void add(Runnable undo) {
        steps.push(undo);
    }

    /** Undo all steps, the last one first. */
    public void rollback() {
        while (!steps.isEmpty()) {
            try {
                steps.pop().run();
            } catch (RuntimeException e) {
                log.error("Could not undo a step of a transfer", e);
            }
        }
    }
}
