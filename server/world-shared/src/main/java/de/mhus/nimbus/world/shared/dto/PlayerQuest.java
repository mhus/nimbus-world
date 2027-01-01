package de.mhus.nimbus.world.shared.dto;

import de.mhus.nimbus.shared.annotations.GenerateTypeScript;

/**
 * Quest a player can work on at the moment.
 *
 * @param name   technical name
 * @param target what the player has to do
 * @param active true for the one the player follows, only its places are marked
 */
@GenerateTypeScript("dto")
public record PlayerQuest(String name, String title, String target, boolean active) {}
