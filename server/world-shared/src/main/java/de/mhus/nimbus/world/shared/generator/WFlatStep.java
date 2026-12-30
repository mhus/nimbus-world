package de.mhus.nimbus.world.shared.generator;

import de.mhus.nimbus.shared.types.Identifiable;
import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

/** State of a flat before a step, so that the step can be undone. Managed by {@link WFlatStepService}. */
@Document(collection = "w_flat_steps")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WFlatStep implements Identifiable {

    @Id
    private String id;

    @Indexed
    private String worldId;

    /** References WFlat.id. */
    @Indexed
    private String flat;

    /** What the step did. */
    private String title;

    /** Compressed JSON of the {@link WFlatState}. */
    private byte[] data;

    private Instant createdAt;
}
