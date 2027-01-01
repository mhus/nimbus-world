package de.mhus.nimbus.world.shared.dto;

import de.mhus.nimbus.shared.annotations.GenerateTypeScript;
import de.mhus.nimbus.shared.annotations.TypeScript;

/**
 * Marked place of a world, shown on the map and in the compass.
 *
 * @param id    unique identifier of the marker
 * @param group who owns the marker, clients replace all markers of a group at once
 * @param label one or two characters that are shown at the place
 * @param color CSS color
 */
@GenerateTypeScript("dto")
public record MapMarker(
        String id,
        String group,
        int x,
        int z,
        String label,
        String color,
        @TypeScript(optional = true) String title) {}
