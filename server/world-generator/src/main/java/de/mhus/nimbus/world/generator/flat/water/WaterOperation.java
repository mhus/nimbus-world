package de.mhus.nimbus.world.generator.flat.water;

import de.mhus.nimbus.world.generator.flat.FlatEditService.Area;
import de.mhus.nimbus.world.generator.flat.FlatManipulator;
import java.util.Map;

/** Operation that can also be drawn into the world without a flat, since it knows where it changes the ground. */
public interface WaterOperation extends FlatManipulator {

    /** All columns that are changed or measured, in world coordinates. */
    Area findArea(Map<String, String> parameters);
}
