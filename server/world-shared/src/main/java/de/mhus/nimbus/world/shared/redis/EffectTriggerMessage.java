package de.mhus.nimbus.world.shared.redis;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.mhus.nimbus.generated.scrawl.ScriptActionDefinition;
import java.util.Set;
import lombok.Builder;
import lombok.Data;

/**
 * Message of the channel "s.t": an effect that all clients with one of the chunks play.
 */
@Data
@Builder
@JsonInclude(JsonInclude.Include.NON_NULL)
public class EffectTriggerMessage {

    private String worldId;
    private String entityId;
    private String effectId;
    private Set<Chunk> chunks;
    private ScriptActionDefinition effect;

    public record Chunk(int cx, int cz) {}
}
