package de.mhus.nimbus.world.shared.gameplay;

import java.util.stream.Stream;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * What somebody cannot do for a while. Each one is an effect of its own, e.g. "paralyze.move:1:4" for four seconds. The
 * other effects go on, e.g. a raised shield.
 */
@Getter
@RequiredArgsConstructor
public enum Paralysis {
    /** Cannot walk, jump or flee */
    MOVE("paralyze.move"),
    /** Cannot attack or raise a shield */
    FIGHT("paralyze.fight");

    /** Type of the resistance against all of them, it shortens the time: resistance.paralyze */
    public static final String RESISTANCE = "paralyze";

    private final String stat;

    public static boolean isParalysis(String stat) {
        return Stream.of(values()).anyMatch(paralysis -> paralysis.stat.equals(stat));
    }
}
