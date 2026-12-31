package de.mhus.nimbus.world.generator.genesis;

public class GenesisConst {
    public static final String INSTRUCTIONS_DOCUMENT_ID = "instructionsId";
    public static final String WORLD_ID = "worldId";
    public static final String COMPOSITION_ID = "compositionId";
    public static final String PHASES = "phases";
    public static final String EPOCH = "epoch";

    /** Without the maps, for a workflow that goes on building and draws them at the end */
    public static final String PHASES_WITHOUT_MAPS =
            "createAll,groundAll,blenderAll,terrainAll,fillerAll,exportAll,structuresAll,compositeImages,waitForChunks";

    /** The maps are drawn from the chunks, so they have to be last. */
    public static final String DEFAULT_PHASES = PHASES_WITHOUT_MAPS + ",imagesAll";
}
