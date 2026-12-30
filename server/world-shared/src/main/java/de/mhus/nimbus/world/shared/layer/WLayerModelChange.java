package de.mhus.nimbus.world.shared.layer;

import de.mhus.nimbus.shared.types.Identifiable;
import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * One change of a {@link WLayerModel} with the state before it, so that the change
 * can be undone. Managed by {@link WLayerModelChangeService}.
 */
@Document(collection = "w_layer_model_changes")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WLayerModelChange implements Identifiable {

    public enum Action {
        PLACE,
        MOVE,
        EDIT,
        RENAME,
        REMOVE
    }

    @Id
    private String id;

    private String worldId;

    /** References WLayer.layerDataId. */
    private String layerDataId;

    private String modelId;

    private String modelName;

    private Action action;

    /** Complete model before the change, null if it did not exist. */
    private WLayerModel before;

    /** WLayerModel.updatedAt after the change, null if the model was removed. */
    private Instant updatedAtAfter;

    private Instant createdAt;
}
