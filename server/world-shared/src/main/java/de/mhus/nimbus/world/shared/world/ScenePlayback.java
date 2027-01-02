package de.mhus.nimbus.world.shared.world;

import java.util.List;

/**
 * A scene that is played now.
 *
 * @param seconds how long it takes
 * @param actors  entities that take part
 * @param missing entities that are not there, e.g. because no player is near or they belong to another epoch. The scene
 *                is played without them, not at all if there is no one
 */
public record ScenePlayback(String scene, double seconds, List<String> actors, List<String> missing) {}
