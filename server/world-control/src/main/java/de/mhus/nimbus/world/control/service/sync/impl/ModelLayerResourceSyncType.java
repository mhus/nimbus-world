package de.mhus.nimbus.world.control.service.sync.impl;

import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.control.service.sync.DocumentTransformer;
import de.mhus.nimbus.world.control.service.sync.ResourceSyncType;
import de.mhus.nimbus.world.shared.dto.ExternalResourceDTO;
import de.mhus.nimbus.world.shared.layer.*;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * Import/export implementation for model layers.
 * Exports MongoDB documents directly as YAML files (preserves all fields).
 * Structure: models/{layerName}/_info.yaml + models/{layerName}/{modelName}.yaml
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ModelLayerResourceSyncType implements ResourceSyncType {

    private final WLayerService layerService;
    private final DocumentTransformer documentTransformer;
    private final ObjectMapper objectMapper;

    @Qualifier("syncYamlMapper")
    private final YAMLMapper yamlMapper;

    @Override
    public String name() {
        return "model";
    }

    @Override
    public ResourceSyncType.ExportResult export(Path dataPath, WorldId worldId, boolean force, boolean removeOvertaken)
            throws IOException {
        Path modelsDir = dataPath.resolve("models");
        Files.createDirectories(modelsDir);

        // Get MODEL layer documents through the owner service
        List<Document> layerDocs = layerService.exportLayerDocuments(worldId.getId(), LayerType.MODEL);

        Set<String> dbLayerNames = new HashSet<>();
        int exported = 0;

        for (Document layerDoc : layerDocs) {
            try {
                String layerName = layerDoc.getString("title");
                String layerDataId = layerDoc.getString("layerDataId");
                if (layerName == null || layerDataId == null) {
                    log.warn("Layer without title or layerDataId, skipping");
                    continue;
                }

                dbLayerNames.add(layerName);
                Path layerDir = modelsDir.resolve(layerName);
                Files.createDirectories(layerDir);

                // Export layer as _info.yaml
                Path infoFile = layerDir.resolve("_info.yaml");
                yamlMapper.writeValue(infoFile.toFile(), layerDoc);
                exported++;

                // Export models for this layer through the owner service
                List<Document> modelDocs = layerService.exportModelDocumentsByLayerDataId(layerDataId);

                for (Document modelDoc : modelDocs) {
                    String modelName = modelDoc.getString("title");
                    if (modelName == null) {
                        log.warn("Model without title, skipping");
                        continue;
                    }

                    Path modelFile = layerDir.resolve(modelName + ".yaml");
                    yamlMapper.writeValue(modelFile.toFile(), modelDoc);
                    exported++;
                }

                log.debug("Exported model layer: {} with {} models", layerName, modelDocs.size());

            } catch (Exception e) {
                log.warn("Failed to export model layer document", e);
            }
        }

        // Remove layer folders not in DB if requested
        int deleted = 0;
        if (removeOvertaken && Files.exists(modelsDir)) {
            try (Stream<Path> layerDirs = Files.list(modelsDir)) {
                for (Path layerDir : layerDirs.filter(Files::isDirectory).toList()) {
                    String layerName = layerDir.getFileName().toString();
                    if (!dbLayerNames.contains(layerName)) {
                        deleteRecursively(layerDir);
                        log.info("Deleted layer folder not in database: {}", layerName);
                        deleted++;
                    }
                }
            }
        }

        return ResourceSyncType.ExportResult.of(exported, deleted);
    }

    @Override
    public ResourceSyncType.ImportResult importData(
            Path dataPath, WorldId worldId, ExternalResourceDTO definition, boolean force, boolean removeOvertaken)
            throws IOException {
        Path modelsDir = dataPath.resolve("models");
        if (!Files.exists(modelsDir)) {
            log.info("No models directory found");
            return ResourceSyncType.ImportResult.of(0, 0);
        }

        Set<String> filesystemLayerNames = new HashSet<>();
        Map<String, Set<String>> filesystemModelNames = new HashMap<>();
        int imported = 0;

        try (Stream<Path> layerDirs = Files.list(modelsDir)) {
            for (Path layerDir : layerDirs.filter(Files::isDirectory).toList()) {
                String layerName = layerDir.getFileName().toString();
                filesystemLayerNames.add(layerName);
                Set<String> modelNames = new HashSet<>();
                filesystemModelNames.put(layerName, modelNames);

                Path infoFile = layerDir.resolve("_info.yaml");
                if (!Files.exists(infoFile)) {
                    log.warn("No _info.yaml found in: {}", layerDir);
                    continue;
                }

                try {
                    // Import layer from _info.yaml
                    Document layerDoc = yamlMapper.readValue(infoFile.toFile(), Document.class);

                    String json = objectMapper.writeValueAsString(layerDoc);
                    Document importLayerDoc = Document.parse(json);

                    // Transform document (worldId replacement + prefix mapping)
                    importLayerDoc = documentTransformer.transformForImport(importLayerDoc, definition);
                    documentTransformer.ensureEpoches(importLayerDoc);

                    // Find existing layer by worldId + title (unique constraint)
                    String targetWorldId = importLayerDoc.getString("worldId");
                    String targetName = importLayerDoc.getString("title");

                    Document existingLayer = layerService
                            .findLayerDocumentByWorldIdAndName(targetWorldId, targetName)
                            .orElse(null);

                    // Check if should import
                    if (!force && existingLayer != null) {
                        Object fileUpdatedAt = importLayerDoc.get("updatedAt");
                        Object dbUpdatedAt = existingLayer.get("updatedAt");
                        if (fileUpdatedAt != null && dbUpdatedAt != null) {
                            if (dbUpdatedAt.toString().compareTo(fileUpdatedAt.toString()) > 0) {
                                log.debug("Skipping layer {} (DB is newer)", layerName);
                                continue;
                            }
                        }
                    }

                    // Upsert the layer through the owner (reconciles _id by worldId + title)
                    layerService.upsertLayerDocument(importLayerDoc);
                    imported++;

                    // Import models
                    try (Stream<Path> modelFiles = Files.list(layerDir)) {
                        for (Path modelFile : modelFiles
                                .filter(f -> f.toString().endsWith(".yaml")
                                        && !"_info.yaml".equals(f.getFileName().toString()))
                                .toList()) {
                            try {
                                Document modelDoc = yamlMapper.readValue(modelFile.toFile(), Document.class);
                                String modelName = modelDoc.getString("title");
                                modelNames.add(modelName);

                                String modelJson = objectMapper.writeValueAsString(modelDoc);
                                Document importModelDoc = Document.parse(modelJson);

                                // Transform document (worldId replacement + prefix mapping)
                                importModelDoc = documentTransformer.transformForImport(importModelDoc, definition);

                                // Find existing model by worldId + layerDataId + title (should be unique)
                                String modelTargetWorldId = importModelDoc.getString("worldId");
                                String modelLayerDataId = importModelDoc.getString("layerDataId");
                                String modelTargetName = importModelDoc.getString("title");

                                Document existingModel = layerService
                                        .findModelDocumentByWorldIdAndLayerDataIdAndName(
                                                modelTargetWorldId, modelLayerDataId, modelTargetName)
                                        .orElse(null);

                                // Check if should import
                                if (!force && existingModel != null) {
                                    Object fileUpdatedAt = importModelDoc.get("updatedAt");
                                    Object dbUpdatedAt = existingModel.get("updatedAt");
                                    if (fileUpdatedAt != null && dbUpdatedAt != null) {
                                        if (dbUpdatedAt.toString().compareTo(fileUpdatedAt.toString()) > 0) {
                                            log.debug("Skipping model {} (DB is newer)", modelName);
                                            continue;
                                        }
                                    }
                                }

                                // Upsert the model through the owner (reconciles _id by worldId + layerDataId + title)
                                layerService.upsertModelDocument(importModelDoc);
                                imported++;

                            } catch (Exception e) {
                                log.warn("Failed to import model from file: " + modelFile, e);
                            }
                        }
                    }

                    log.debug("Imported model layer: {}", layerName);

                } catch (Exception e) {
                    log.warn("Failed to import model layer from: " + layerDir, e);
                }
            }
        }

        // Remove overtaken if requested
        int deleted = 0;
        if (removeOvertaken) {
            List<WLayer> dbLayers = layerService.findLayersByWorld(worldId.getId()).stream()
                    .filter(l -> l.getLayerType() == LayerType.MODEL)
                    .toList();

            for (WLayer layer : dbLayers) {
                if (!filesystemLayerNames.contains(layer.getName())) {
                    layerService.deleteLayer(worldId.getId(), layer.getName());
                    log.info("Deleted model layer not in filesystem: {}", layer.getName());
                    deleted++;
                } else if (filesystemModelNames.containsKey(layer.getName())) {
                    // Remove models within this layer
                    Set<String> fsModels = filesystemModelNames.get(layer.getName());
                    List<WLayerModel> dbModels = layerService.findModelsByLayerDataId(layer.getLayerDataId());
                    for (WLayerModel model : dbModels) {
                        if (!fsModels.contains(model.getName())) {
                            layerService.deleteModel(model);
                            log.info("Deleted model not in filesystem: {}/{}", layer.getName(), model.getName());
                            deleted++;
                        }
                    }
                }
            }
        }

        return ResourceSyncType.ImportResult.of(imported, deleted);
    }

    /**
     * Delete directory recursively.
     */
    private void deleteRecursively(Path path) throws IOException {
        if (Files.isDirectory(path)) {
            try (Stream<Path> entries = Files.list(path)) {
                for (Path entry : entries.toList()) {
                    deleteRecursively(entry);
                }
            }
        }
        Files.delete(path);
    }
}
