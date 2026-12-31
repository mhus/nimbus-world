package de.mhus.nimbus.world.generator.genesis;

public class GenesisConst {
    /** Name of the workflow that creates a whole world */
    public static final String WORKFLOW = "genesis";

    public static final String INSTRUCTIONS_DOCUMENT_ID = "instructionsId";
    public static final String WORLD_ID = "worldId";
    public static final String COMPOSITION_ID = "compositionId";
    public static final String PHASES = "phases";
    public static final String EPOCH = "epoch";
    public static final String INSTRUCTIONS = "instructions";

    /** Name of the new world, otherwise the AI finds one */
    public static final String WORLD_NAME = "worldName";

    /** Name of a zone of the world, to create the zone instead. The world has to exist. */
    public static final String ZONE = "zone";

    public static final String TITLE = "title";
    public static final String DESCRIPTION = "description";

    /** Who can play the world, a WorldInstanceType. A world with a story needs instances. */
    public static final String INSTANCE_TYPE = "instanceType";

    /** Composition as JSON, or the id of its document. With one nothing has to be translated from the instructions. */
    public static final String COMPOSITION = "composition";

    public static final String TRANSLATION_DOCUMENT_ID = "translationDocumentId";

    /** The same seed arranges a composition in the same way */
    public static final String SEED = "seed";

    public static final String OCEAN_BORDER_RINGS = "oceanBorderRings";

    /** Without the maps, for a workflow that goes on building and draws them at the end */
    public static final String PHASES_WITHOUT_MAPS =
            "createAll,groundAll,blenderAll,terrainAll,fillerAll,exportAll,structuresAll,compositeImages,waitForChunks";

    /** The maps are drawn from the chunks, so they have to be last. */
    public static final String DEFAULT_PHASES = PHASES_WITHOUT_MAPS + ",imagesAll";
}
