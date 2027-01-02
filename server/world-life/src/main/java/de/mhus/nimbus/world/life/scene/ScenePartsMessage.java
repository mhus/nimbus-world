package de.mhus.nimbus.world.life.scene;

import java.util.List;

/** A scene begins. Every pod takes the parts of the entities it simulates. */
public record ScenePartsMessage(String worldId, String scene, List<ScenePart> parts) {

    public static final String CHANNEL = "scene.parts";
}
