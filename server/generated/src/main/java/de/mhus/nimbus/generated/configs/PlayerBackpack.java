/*
 * Source TS: EngineConfiguration.ts
 * Original TS: 'interface PlayerBackpack'
 */
package de.mhus.nimbus.generated.configs;

@com.fasterxml.jackson.annotation.JsonIgnoreProperties(ignoreUnknown = true)
@org.springframework.aot.hint.annotation.Reflective
@lombok.Data
@lombok.experimental.SuperBuilder
@lombok.NoArgsConstructor
@lombok.AllArgsConstructor(access = lombok.AccessLevel.PROTECTED)
public class PlayerBackpack {
    @com.fasterxml.jackson.annotation.JsonProperty("itemIds")
    private java.util.Map<String, Integer> itemIds;
    @com.fasterxml.jackson.annotation.JsonProperty("wearingItemIds")
    private java.util.Map<WEARABLE_SLOT, String> wearingItemIds;
    @com.fasterxml.jackson.annotation.JsonProperty("activeHandPair")
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    private Integer activeHandPair;
}
