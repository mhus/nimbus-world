package de.mhus.nimbus.world.shared.layer;

import de.mhus.nimbus.generated.types.Vector3Int;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Combines a {@link WLayerModel} with the models it references. All models of a
 * reference chain share one local coordinate system; blocks of the referencing
 * model replace blocks of the referenced one at the same position. Only the mount
 * point and rotation of the placed model itself apply, those of a referenced
 * model describe where that one stands.
 */
@Component
@RequiredArgsConstructor
@Slf4j
class LayerModelResolver {

    private static final int MAX_DEPTH = 10;

    private final WLayerModelRepository modelRepository;

    /** All blocks of the model at their world position. */
    Collection<LayerBlock> resolveWorldBlocks(WLayerModel model) {
        Map<Vector3Int, LayerBlock> blocks = merge(referenceChain(model));
        ModelTransform transform = ModelTransform.of(model);
        blocks.replaceAll((position, layerBlock) -> LayerBlock.builder()
                .block(transform.toWorld(layerBlock.getBlock()))
                .group(layerBlock.getGroup())
                .metadata(layerBlock.getMetadata())
                .build());
        return blocks.values();
    }

    /** Blocks the model takes over from its references, by position in model coordinates. */
    Map<Vector3Int, LayerBlock> resolveReferencedBlocks(WLayerModel model) {
        List<WLayerModel> chain = referenceChain(model);
        return merge(chain.subList(1, chain.size()));
    }

    /** Blocks by position in model coordinates, earlier models replace later ones. */
    private static Map<Vector3Int, LayerBlock> merge(List<WLayerModel> chain) {
        Map<Vector3Int, LayerBlock> blocks = new LinkedHashMap<>();
        for (WLayerModel part : chain.reversed()) {
            for (LayerBlock layerBlock : contentOf(part)) {
                if (hasPosition(layerBlock)) {
                    blocks.put(layerBlock.getBlock().getPosition(), layerBlock);
                }
            }
        }
        return blocks;
    }

    /** The block a model shows at a world position, in model coordinates. */
    Optional<LayerBlock> findBlock(WLayerModel model, int worldX, int worldY, int worldZ) {
        Vector3Int position = ModelTransform.of(model)
                .toLocal(Vector3Int.builder().x(worldX).y(worldY).z(worldZ).build());
        return referenceChain(model).stream()
                .flatMap(part -> contentOf(part).stream())
                .filter(LayerModelResolver::hasPosition)
                .filter(layerBlock -> position.equals(layerBlock.getBlock().getPosition()))
                .findFirst();
    }

    /** The model followed by the models it is based on. */
    private List<WLayerModel> referenceChain(WLayerModel model) {
        List<WLayerModel> chain = new ArrayList<>();
        chain.add(model);
        Set<String> visited = new HashSet<>();
        String reference = model.getReferenceModelId();
        while (reference != null && !reference.isBlank()) {
            if (!visited.add(reference) || chain.size() > MAX_DEPTH) {
                log.warn("Reference chain of model {} is circular or too long at {}", model.getName(), reference);
                break;
            }
            WLayerModel referenced = findReferenced(reference).orElse(null);
            if (referenced == null) {
                break;
            }
            chain.add(referenced);
            reference = referenced.getReferenceModelId();
        }
        return chain;
    }

    /** Resolve a reference in the format {@code worldId/name}. */
    private Optional<WLayerModel> findReferenced(String reference) {
        int slash = reference.lastIndexOf('/');
        if (slash <= 0) {
            log.warn("Invalid referenceModelId, expected 'worldId/name': {}", reference);
            return Optional.empty();
        }
        List<WLayerModel> models =
                modelRepository.findByWorldIdAndName(reference.substring(0, slash), reference.substring(slash + 1));
        if (models.isEmpty()) {
            log.warn("Referenced model not found: {}", reference);
            return Optional.empty();
        }
        if (models.size() > 1) {
            log.warn("Referenced model is not unique, using the first of {}: {}", models.size(), reference);
        }
        return Optional.of(models.getFirst());
    }

    private static List<LayerBlock> contentOf(WLayerModel model) {
        return model.getContent() == null ? List.of() : model.getContent();
    }

    private static boolean hasPosition(LayerBlock layerBlock) {
        return layerBlock.getBlock() != null && layerBlock.getBlock().getPosition() != null;
    }
}
