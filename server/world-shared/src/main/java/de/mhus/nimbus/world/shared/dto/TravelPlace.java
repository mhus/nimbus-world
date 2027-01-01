package de.mhus.nimbus.world.shared.dto;

import de.mhus.nimbus.shared.annotations.GenerateTypeScript;
import de.mhus.nimbus.shared.annotations.TypeScript;

/**
 * Place a player can travel to from the map.
 *
 * @param id    unique in the world
 * @param title title of the hex, null for the start of the world
 */
@GenerateTypeScript("dto")
public record TravelPlace(
        String id, @TypeScript(optional = true) String title, int x, int z) {}
