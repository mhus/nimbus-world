package de.mhus.nimbus.world.shared.dto;

import de.mhus.nimbus.shared.annotations.GenerateTypeScript;
import java.util.List;

/**
 * Hex a session can start in. Each variant of a hex has its own entry point.
 *
 * @param title   title of the hex, its position if it has none
 * @param epoches epochs in which the hex has this entry point
 */
@GenerateTypeScript("dto")
public record HexEntryPoint(int q, int r, String title, List<Integer> epoches) {}
