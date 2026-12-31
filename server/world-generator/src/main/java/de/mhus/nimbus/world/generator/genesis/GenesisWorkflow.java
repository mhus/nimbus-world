package de.mhus.nimbus.world.generator.genesis;

import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.shared.utils.LocationService;
import de.mhus.nimbus.world.ai.model.AiChat;
import de.mhus.nimbus.world.ai.model.AiChatException;
import de.mhus.nimbus.world.ai.model.AiChatOptions;
import de.mhus.nimbus.world.ai.model.AiModelService;
import de.mhus.nimbus.world.generator.composer.build.HexComposition;
import de.mhus.nimbus.world.generator.map.HexMapWorkflow;
import de.mhus.nimbus.world.generator.translator.TranslateInstructionJobExecutor;
import de.mhus.nimbus.world.shared.workflow.MethodBasedWorkflow;
import de.mhus.nimbus.world.shared.workflow.OnSuccess;
import de.mhus.nimbus.world.shared.workflow.WorkflowContext;
import de.mhus.nimbus.world.shared.workflow.WorkflowException;
import de.mhus.nimbus.world.shared.workflow.WorkflowJobExecutor;
import de.mhus.nimbus.world.shared.workflow.WorkflowService;
import de.mhus.nimbus.world.shared.world.EpochService;
import de.mhus.nimbus.world.shared.world.WDocumentService;
import de.mhus.nimbus.world.shared.world.WEpochMeta;
import de.mhus.nimbus.world.shared.world.WWorldService;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.logging.log4j.util.Strings;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;

/**
 * Genesis Workflow - Orchestrates complete world generation from instructions.
 *
 * Workflow Steps:
 * 1. Generate world name from instructions using AI
 * 2. Validate world name (only a-zA-Z0-9_, NO '-')
 * 3. Check if world doesn't already exist
 * 4. Create worldId from regionId:worldName
 * 5. Save instructions as document in 'generator_instructions' collection
 * 6. Execute Day1WorldCreate workflow to create world
 * 7. Execute Day2Planning workflow to plan world composition
 * 8. Execute Day3Generation workflow to generate terrain
 * 9. Execute Day4FloraFauna workflow to generate flora (and later fauna)
 * 10. Execute Day5Environment workflow to generate weather configuration
 * 11. Execute HexMapWorkflow to draw the maps of the finished world
 *
 * Parameters:
 * - instructions: Textual description of the world to generate, not needed with a composition
 * - composition: optional HexComposition as JSON (readme/composer-format.md), it is used instead of translating the
 *   instructions by AI
 * - worldName: optional name of the world instead of one by the AI
 * - title, description, instanceType: optional settings of the world, see Day1WorldCreate
 * - seed, oceanBorderRings: optional settings for the composer, see ApplyTranslatedInstructionJobExecutor
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class GenesisWorkflow extends MethodBasedWorkflow {

    private static final String INSTRUCTIONS_COLLECTION = "generator_instructions";
    private static final String PARAM_INSTRUCTIONS = GenesisConst.INSTRUCTIONS;

    /** Parameters that belong to the world itself */
    private static final List<String> WORLD_PARAMETERS =
            List.of(GenesisConst.TITLE, GenesisConst.DESCRIPTION, GenesisConst.INSTANCE_TYPE);

    /** Parameters for the composer */
    private static final List<String> COMPOSER_PARAMETERS = List.of(GenesisConst.SEED, GenesisConst.OCEAN_BORDER_RINGS);

    private final AiModelService aiModelService;
    private final WWorldService worldService;
    private final EpochService epochService;
    private final WDocumentService documentService;
    private final LocationService locationService;
    private final WorkflowService workflowService;

    @Override
    public String name() {
        return GenesisConst.WORKFLOW;
    }

    @Override
    public Map<String, Object> initialize(String contextWorldId, Map<String, String> params) throws WorkflowException {
        String composition = params.get(GenesisConst.COMPOSITION);
        if (Strings.isBlank(params.get(PARAM_INSTRUCTIONS)) && Strings.isBlank(composition)) {
            throw new WorkflowException((String) null, "Parameter 'instructions' or 'composition' is required");
        }
        Map<String, Object> parameters = new HashMap<>();
        parameters.put(PARAM_INSTRUCTIONS, Objects.requireNonNullElse(params.get(PARAM_INSTRUCTIONS), ""));
        if (Strings.isNotBlank(composition)) {
            requireFeatures(composition);
            parameters.put(GenesisConst.COMPOSITION, composition);
            if (Strings.isBlank(params.get(GenesisConst.WORLD_NAME))) {
                throw new WorkflowException((String) null, "A composition needs the parameter 'worldName'");
            }
        }
        String worldName = params.get(GenesisConst.WORLD_NAME);
        if (Strings.isNotBlank(worldName)) {
            String zone = params.get(GenesisConst.ZONE);
            requireFreeName(contextWorldId, worldName, zone);
            parameters.put(GenesisConst.WORLD_NAME, worldName);
            if (Strings.isNotBlank(zone)) {
                parameters.put(GenesisConst.ZONE, zone);
            }
        }
        for (String name : Stream.concat(WORLD_PARAMETERS.stream(), COMPOSER_PARAMETERS.stream())
                .toList()) {
            if (Strings.isNotBlank(params.get(name))) {
                parameters.put(name, params.get(name));
            }
        }
        return parameters;
    }

    /** Fail before a world is created that nothing can be built in. */
    private void requireFeatures(String composition) throws WorkflowException {
        try {
            HexComposition parsed = HexComposition.parse(composition);
            if (parsed.getFeatures() == null || parsed.getFeatures().isEmpty()) {
                throw new WorkflowException((String) null, "The composition has no features");
            }
        } catch (JacksonException e) {
            throw new WorkflowException((String) null, "Invalid composition: " + e.getMessage(), e);
        }
    }

    /** @param zone name of the zone to create in the world, blank for a new world */
    private void requireFreeName(String contextWorldId, String worldName, String zone) throws WorkflowException {
        if (!isValidWorldName(worldName) || Strings.isNotBlank(zone) && !isValidWorldName(zone)) {
            throw new WorkflowException(
                    (String) null,
                    "Name of a world or zone is 3 to 20 letters, digits or _, not " + worldName
                            + (Strings.isBlank(zone) ? "" : " " + zone));
        }
        String regionId = regionOf(contextWorldId);
        if (Strings.isNotBlank(zone) && !worldService.existsWorld(worldIdOf(regionId, worldName, null))) {
            throw new WorkflowException(
                    (String) null, "A zone needs its main world first: " + worldIdOf(regionId, worldName, null));
        }
        String worldId = worldIdOf(regionId, worldName, zone);
        if (worldService.existsWorld(worldId)) {
            throw new WorkflowException((String) null, "World already exists: " + worldId);
        }
    }

    private static String worldIdOf(String regionId, String worldName, String zone) {
        return regionId + ":" + worldName + (Strings.isBlank(zone) ? "" : ":" + zone);
    }

    private static String regionOf(String contextWorldId) throws WorkflowException {
        return WorldId.of(contextWorldId)
                .orElseThrow(() -> new WorkflowException((String) null, "Invalid context worldId: " + contextWorldId))
                .getCollectionRegion();
    }

    @Override
    public void start(WorkflowContext context) throws WorkflowException {
        context.updateWorkflowStatus("generateWorldName");

        String instructions = (String) context.getParameters().get(PARAM_INSTRUCTIONS);

        String regionId = regionOf(context.getWorldId());

        // Try to generate a valid and unique world name, if there is none given
        String worldName = (String) context.getParameters().get(GenesisConst.WORLD_NAME);
        String newWorldId = worldName == null
                ? null
                : worldIdOf(
                        regionId, worldName, (String) context.getParameters().get(GenesisConst.ZONE));
        final int maxAttempts = 10;
        final List<String> rejectedNames = new ArrayList<>();

        for (int attempt = 1; worldName == null && attempt <= maxAttempts; attempt++) {
            log.info("Generating world name, attempt {}/{}", attempt, maxAttempts);

            // Generate world name using AI
            String candidateName = generateWorldName(instructions, rejectedNames, attempt);

            // Validate world name
            if (!isValidWorldName(candidateName)) {
                log.warn("Generated world name contains invalid characters: {}", candidateName);
                rejectedNames.add(candidateName);
                continue;
            }

            // Create worldId and check if it exists
            String candidateWorldId = regionId + ":" + candidateName;
            if (worldService.existsWorld(candidateWorldId)) {
                log.warn("World already exists: {}", candidateWorldId);
                rejectedNames.add(candidateName);
                continue;
            }

            // Found a valid and unique name!
            worldName = candidateName;
            newWorldId = candidateWorldId;
            log.info("Successfully generated world name: {} -> worldId: {}", worldName, newWorldId);
            break;
        }

        // Check if we found a valid name
        if (worldName == null) {
            throw new WorkflowException(
                    null,
                    "Failed to generate a valid and unique world name after " + maxAttempts + " attempts. "
                            + "Rejected names: " + String.join(", ", rejectedNames));
        }

        // Make variables effectively final for use in lambdas
        final String finalWorldName = worldName;
        final String finalNewWorldId = newWorldId;

        // Store worldId and worldName in journal
        context.addRecord(new NewWorldIdRecord(finalNewWorldId));
        context.addRecord(new WorldNameRecord(finalWorldName));

        // Save instructions as document in the NEW world
        WorldId newWorld = WorldId.of(finalNewWorldId)
                .orElseThrow(() -> new WorkflowException(null, "Failed to create WorldId: " + finalNewWorldId));

        String instructionsDocId = UUID.randomUUID().toString();
        documentService.save(newWorld, INSTRUCTIONS_COLLECTION, instructionsDocId, doc -> {
            doc.setName("instructions-" + finalWorldName);
            doc.setTitle("Generation Instructions for " + finalWorldName);
            doc.setContent(instructions);
        });
        log.info("Saved instructions document: {}", instructionsDocId);

        // Store instructions document ID in journal
        context.addRecord(new InstructionsDocIdRecord(instructionsDocId));
        saveComposition(context, newWorld, instructionsDocId);

        // Start Day1: Create World
        context.updateWorkflowStatus("day1WorldCreate");
        context.enqueueJob(
                WorkflowJobExecutor.NAME,
                "genesis-day1-world-create",
                locationService.getApplicationServiceName(),
                "Day1: Create World " + finalWorldName,
                selectParameters(context, WORLD_PARAMETERS, Map.of(GenesisConst.WORLD_ID, finalNewWorldId)));
    }

    /** A given composition takes the place of the translated instructions. */
    private void saveComposition(WorkflowContext context, WorldId newWorld, String instructionsDocId) {
        String composition = (String) context.getParameters().get(GenesisConst.COMPOSITION);
        if (composition == null) {
            return;
        }
        String documentId = UUID.randomUUID().toString();
        documentService.save(newWorld, TranslateInstructionJobExecutor.TRANSLATIONS_COLLECTION, documentId, doc -> {
            doc.setName("composition-" + newWorld.getWorldName());
            doc.setTitle("Composition of " + newWorld.getWorldName());
            doc.setFormat("json");
            doc.setContent(composition);
            doc.setMetadata(new HashMap<>(Map.of("instructionsDocumentId", instructionsDocId)));
        });
        context.addRecord(new TranslationDocIdRecord(documentId));
    }

    private static Map<String, String> selectParameters(
            WorkflowContext context, List<String> names, Map<String, String> others) {
        Map<String, String> selected = new HashMap<>(others);
        for (String name : names) {
            if (context.getParameters().get(name) instanceof String value) {
                selected.put(name, value);
            }
        }
        return selected;
    }

    @OnSuccess("day1WorldCreate")
    public void onDay1Success(WorkflowContext context) throws WorkflowException {
        log.info("Day1 completed successfully");

        String newWorldId = context.getLastJournalRecord(NewWorldIdRecord.class)
                .orElseThrow(() -> new WorkflowException(null, "newWorldId not found"))
                .getValue();

        log.info("Migrate workflow {} to the new worldId {}", context.getWorkflowId(), newWorldId);
        workflowService.emigrateToWorld(context, newWorldId, "migrateToNewWorld");
    }

    @OnSuccess("migrateToNewWorld")
    public void onMigrateToNewWorldSuccess(WorkflowContext context) throws WorkflowException {

        log.info("Starting Day2 in world: {}", context.getWorldId());

        String instructionsDocId = context.getLastJournalRecord(InstructionsDocIdRecord.class)
                .orElseThrow(() -> new WorkflowException(null, "instructionsDocId not found"))
                .getValue();

        Map<String, String> planning = selectParameters(
                context, COMPOSER_PARAMETERS, Map.of(GenesisConst.INSTRUCTIONS_DOCUMENT_ID, instructionsDocId));
        context.getLastJournalRecord(TranslationDocIdRecord.class)
                .ifPresent(translation -> planning.put(GenesisConst.TRANSLATION_DOCUMENT_ID, translation.getValue()));

        // Start Day2: Planning (in context of NEW world)
        // location format: serviceName or serviceName:worldId
        context.updateWorkflowStatus("day2Planning");
        context.enqueueJob(
                WorkflowJobExecutor.NAME,
                "genesis-day2-planning",
                locationService.getApplicationServiceName(),
                "Day2: Planning",
                planning);
    }

    @OnSuccess("day2Planning")
    public void onDay2Success(WorkflowContext context) throws WorkflowException {
        log.info("Day2 completed successfully");

        // Extract composition document ID from Day2 result
        String compositionDocId = context.getJobResultString("documentId")
                .orElseThrow(() -> new WorkflowException(null, "Day2Planning did not return 'documentId' in result"));

        // Store composition document ID in journal
        context.addRecord(new CompositionDocIdRecord(compositionDocId));

        String newWorldId = context.getLastJournalRecord(NewWorldIdRecord.class)
                .orElseThrow(() -> new WorkflowException(null, "newWorldId not found"))
                .getValue();
        log.info("Starting Day3 in world: {} with composition: {}", newWorldId, compositionDocId);

        // Start Day3: Generation (in context of NEW world)
        // location format: serviceName or serviceName:worldId
        context.updateWorkflowStatus("day3Generation");
        context.enqueueJob(
                WorkflowJobExecutor.NAME,
                "genesis-day3-generation",
                locationService.getApplicationServiceName(),
                "Day3: Generation",
                Map.of(
                        GenesisConst.COMPOSITION_ID,
                        compositionDocId,
                        GenesisConst.PHASES,
                        GenesisConst.PHASES_WITHOUT_MAPS));
    }

    @OnSuccess("day3Generation")
    public void onDay3Success(WorkflowContext context) throws WorkflowException {
        log.info("Day3 completed successfully");

        String compositionDocId = context.getLastJournalRecord(CompositionDocIdRecord.class)
                .orElseThrow(() -> new WorkflowException(null, "compositionDocId not found"))
                .getValue();

        log.info("Starting Day4 (Flora/Fauna) with composition: {}", compositionDocId);

        context.updateWorkflowStatus("day4FloraFauna");
        context.enqueueJob(
                WorkflowJobExecutor.NAME,
                "genesis-day4-flora-fauna",
                locationService.getApplicationServiceName(),
                "Day4: Flora & Fauna",
                Map.of(GenesisConst.COMPOSITION_ID, compositionDocId, GenesisConst.EPOCH, "0"));
    }

    @OnSuccess("day4FloraFauna")
    public void onDay4Success(WorkflowContext context) throws WorkflowException {
        log.info("Day4 completed successfully");

        String compositionDocId = context.getLastJournalRecord(CompositionDocIdRecord.class)
                .orElseThrow(() -> new WorkflowException(null, "compositionDocId not found"))
                .getValue();

        log.info("Starting Day5 (Environment) with composition: {}", compositionDocId);

        context.updateWorkflowStatus("day5Environment");
        context.enqueueJob(
                WorkflowJobExecutor.NAME,
                "genesis-day5-environment",
                locationService.getApplicationServiceName(),
                "Day5: Environment",
                Map.of(GenesisConst.COMPOSITION_ID, compositionDocId, GenesisConst.EPOCH, "0"));
    }

    @OnSuccess("day5Environment")
    public void onDay5Success(WorkflowContext context) throws WorkflowException {
        log.info("Day5 completed successfully, drawing maps");

        context.updateWorkflowStatus("drawMaps");
        context.enqueueJob(
                WorkflowJobExecutor.NAME,
                HexMapWorkflow.NAME,
                locationService.getApplicationServiceName(),
                "Maps",
                Map.of(HexMapWorkflow.EPOCH, "0"));
    }

    @OnSuccess("drawMaps")
    public void onDrawMapsSuccess(WorkflowContext context) throws WorkflowException {
        log.info("Maps completed successfully");
        copyNextEpoch(context);
    }

    @OnSuccess("copyEpoch")
    public void onCopyEpochSuccess(WorkflowContext context) throws WorkflowException {
        copyNextEpoch(context);
    }

    /** A zone is generated for epoch 0 and has to be there in the later epochs of its main world too. */
    private void copyNextEpoch(WorkflowContext context) throws WorkflowException {
        String newWorldId = context.getLastJournalRecord(NewWorldIdRecord.class)
                .orElseThrow(() -> new WorkflowException(null, "newWorldId not found"))
                .getValue();
        int done = context.getLastJournalRecord(CopiedEpochRecord.class)
                .map(CopiedEpochRecord::getEpoch)
                .orElse(0);
        Optional<WEpochMeta> next = epochService.list(newWorldId).stream()
                .filter(epoch -> epoch.getEpoch() > done)
                .findFirst();
        if (next.isEmpty()) {
            complete(context, newWorldId);
            return;
        }
        int epoch = next.get().getEpoch();
        int source = Objects.requireNonNullElse(next.get().getParentEpoch(), 0);
        context.addRecord(new CopiedEpochRecord(epoch));
        context.updateWorkflowStatus("copyEpoch");
        context.enqueueJob(
                EpochService.CREATE_JOB,
                EpochService.CREATE_JOB,
                null,
                "Epoch " + epoch,
                Map.of("sourceEpoch", String.valueOf(source), "newEpoch", String.valueOf(epoch)));
    }

    private void complete(WorkflowContext context, String newWorldId) throws WorkflowException {
        String worldName = context.getLastJournalRecord(WorldNameRecord.class)
                .orElseThrow(() -> new WorkflowException(null, "worldName not found"))
                .getValue();
        String instructionsDocId = context.getLastJournalRecord(InstructionsDocIdRecord.class)
                .orElseThrow(() -> new WorkflowException(null, "instructionsDocId not found"))
                .getValue();
        String compositionDocId = context.getLastJournalRecord(CompositionDocIdRecord.class)
                .orElseThrow(() -> new WorkflowException(null, "compositionDocId not found"))
                .getValue();

        log.info("Genesis workflow completed successfully for world: {} ({})", worldName, newWorldId);

        context.doComplete(Map.of(
                "worldId", newWorldId,
                "worldName", worldName,
                "instructionsDocId", instructionsDocId,
                "compositionDocId", compositionDocId));
    }

    /**
     * Generate a valid world name from instructions using AI.
     * The AI is prompted to create a short, memorable name that follows naming conventions.
     *
     * @param instructions The world generation instructions
     * @param rejectedNames List of previously rejected names to avoid
     * @param attempt Current attempt number
     */
    private String generateWorldName(String instructions, List<String> rejectedNames, int attempt)
            throws WorkflowException {
        log.info(
                "Generating world name from instructions (length: {} chars), attempt: {}",
                instructions.length(),
                attempt);

        // Create AI chat model with slightly higher temperature for retries
        double temperature = 0.7 + (attempt - 1) * 0.05; // Increase creativity with each attempt
        AiChatOptions options = AiChatOptions.builder()
                .temperature(Math.min(temperature, 1.0)) // Cap at 1.0
                .maxTokens(100) // Short response - just a name
                .build();

        Optional<AiChat> chatOpt = aiModelService.createChat("default:chat", options);
        if (chatOpt.isEmpty()) {
            throw new WorkflowException((String) null, "AI model not available. Cannot generate world name.");
        }

        AiChat chat = chatOpt.get();

        // Build prompt with rejected names if any
        String rejectedNamesSection = "";
        if (!rejectedNames.isEmpty()) {
            rejectedNamesSection = """

                IMPORTANT: The following names have already been rejected (either invalid or already exist):
                %s

                Please generate a DIFFERENT name that is unique.
                """.formatted(String.join(", ", rejectedNames));
        }

        String prompt = """
            Based on the following world generation instructions, create a short, memorable world name.

            Requirements:
            - Only use letters (a-z, A-Z), numbers (0-9), and underscores (_)
            - NO hyphens (-) or other special characters
            - Between 3 and 20 characters long
            - Should be descriptive and related to the world's theme
            - Use snake_case or PascalCase style
            %s
            Instructions:
            %s

            Respond with ONLY the world name, nothing else.
            Example good names: "fantasy_realm", "SciFiStation", "medieval_kingdom"
            """.formatted(rejectedNamesSection, instructions);

        // Call AI
        String response;
        try {
            response = chat.ask(prompt);
        } catch (AiChatException e) {
            log.error("AI chat failed during world name generation", e);
            throw new WorkflowException((String) null, "Failed to generate world name: " + e.getMessage(), e);
        }

        if (Strings.isBlank(response)) {
            throw new WorkflowException((String) null, "AI returned empty world name");
        }

        // Clean response (remove any surrounding whitespace or quotes)
        String worldName = response.trim()
                .replaceAll("^[\"']|[\"']$", "") // Remove surrounding quotes
                .replaceAll("\\s+", "_"); // Replace spaces with underscores

        log.info("Generated world name: {}", worldName);
        return worldName;
    }

    /**
     * Validate world name contains only allowed characters.
     * Allowed: a-zA-Z0-9_
     * NOT allowed: - (hyphen) and other special characters
     */
    private boolean isValidWorldName(String worldName) {
        if (Strings.isBlank(worldName)) {
            return false;
        }

        // Check length
        if (worldName.length() < 3 || worldName.length() > 20) {
            log.warn("World name length invalid: {} (must be 3-20 characters)", worldName.length());
            return false;
        }

        // Check characters - only a-zA-Z0-9_ allowed
        if (!worldName.matches("^[a-zA-Z0-9_]+$")) {
            log.warn("World name contains invalid characters: {}", worldName);
            return false;
        }

        return true;
    }

    @Override
    public void completeWorkflow(WorkflowContext context, String status) throws WorkflowException {
        // Cleanup if needed
    }
}
