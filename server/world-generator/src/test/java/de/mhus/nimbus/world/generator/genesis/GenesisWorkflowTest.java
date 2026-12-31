package de.mhus.nimbus.world.generator.genesis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.lenient;

import de.mhus.nimbus.world.shared.workflow.WorkflowException;
import de.mhus.nimbus.world.shared.world.WWorldService;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class GenesisWorkflowTest {

    private static final String REGION = "@region:earth";
    private static final String COMPOSITION = """
            {
              // comments are allowed
              "name": "bay",
              "features": [
                {"featureType": "biome", "name": "village", "type": "PLAINS", "shape": "CIRCLE"}
              ]
            }""";

    @Mock
    private WWorldService worldService;

    @InjectMocks
    private GenesisWorkflow workflow;

    @BeforeEach
    void setUp() {
        lenient().when(worldService.existsWorld("earth:taken")).thenReturn(true);
    }

    @Test
    void acceptsACompositionInsteadOfInstructions() throws WorkflowException {
        Map<String, Object> parameters = workflow.initialize(
                REGION, Map.of("composition", COMPOSITION, "worldName", "bay", "title", "The bay", "seed", "7"));

        assertThat(parameters)
                .containsEntry("composition", COMPOSITION)
                .containsEntry("worldName", "bay")
                .containsEntry("title", "The bay")
                .containsEntry("seed", "7")
                .doesNotContainKey("oceanBorderRings");
    }

    @Test
    void refusesWhatCanNotBecomeAWorld() {
        assertInvalid(Map.of(), "'instructions' or 'composition'");
        assertInvalid(Map.of("composition", COMPOSITION), "needs the parameter 'worldName'");
        assertInvalid(Map.of("composition", "{\"name\":\"bay\"}", "worldName", "bay"), "no features");
        assertInvalid(Map.of("composition", "{", "worldName", "bay"), "Invalid composition");
        assertInvalid(Map.of("instructions", "a bay", "worldName", "the bay"), "3 to 20 letters");
        assertInvalid(Map.of("instructions", "a bay", "worldName", "taken"), "already exists");
    }

    private void assertInvalid(Map<String, String> parameters, String message) {
        assertThatThrownBy(() -> workflow.initialize(REGION, parameters))
                .isInstanceOf(WorkflowException.class)
                .hasMessageContaining(message);
    }
}
