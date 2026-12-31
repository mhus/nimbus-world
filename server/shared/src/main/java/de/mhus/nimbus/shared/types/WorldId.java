package de.mhus.nimbus.shared.types;

import java.util.Optional;

/*
 * WorldId represents a unique identifier for a world in the
 * format: "regionId:worldName[:zone[:instance]]".
 * e.g.
 * - regionId:worldName::instance
 * - regionId:worldName:zone:instance
 * - regionId:worldName::
 *
 * - worldName without zone is main world
 * - worldName with zone is zone world
 * - main or zone without instance is a base world
 * - instance is an instance world
 * - full id is a world id with all parts but zone and instance could be empty
 *
 * - if zone is empty it's a main world
 *
 * or starts with @ for collections:
 * @collection:collectinId
 *
 * Every part is a string 'a-zA-Z0-9_-' from 1 to 64 characters.
 */
public class WorldId implements Comparable<WorldId> {
    public static final String COLLECTION_REGION = "@region";
    public static final String COLLECTION_SHARED = "@shared";
    public static final String COLLECTION_PUBLIC = "@public";

    private String id;
    private String regionId;
    private String worldName;
    private String zone;
    private String instance;
    private String fullId;

    private WorldId(String id) {
        this.id = id;
    }

    public static WorldId unchecked(String worldId) {
        if (worldId == null) throw new NullPointerException("worldId is null");
        return new WorldId(worldId);
    }

    public static String worldWithInstance(String worldId, String instanceId) {
        if (instanceId == null || instanceId.isBlank()) {
            return worldId;
        }
        // ensure we append at the right position depending on existing parts
        var parts = worldId.split(":", 4);
        if (parts.length == 2) {
            // regionId:worldName -> regionId:worldName::instanceId
            return worldId + "::" + instanceId;
        } else if (parts.length == 3) {
            // regionId:worldName:zone -> regionId:worldName:zone:instanceId
            return worldId + ":" + instanceId;
        } else if (parts.length == 4) {
            // already has instance slot, replace it
            return parts[0] + ":" + parts[1] + ":" + parts[2] + ":" + instanceId;
        }
        return worldId + "::" + instanceId;
    }

    public String getId() {
        parseId();
        return id;
    }

    public String getRegionId() {
        parseId();
        return regionId;
    }

    public String getWorldName() {
        parseId();
        return worldName;
    }

    public String getZone() {
        parseId();
        return zone;
    }

    public String getInstance() {
        parseId();
        return instance;
    }

    /**
     * Returns the full id string with all 4 parts: regionId:worldName:zone:instance
     * Zone and instance may be empty strings.
     */
    public String getFullId() {
        parseId();
        if (fullId == null) {
            fullId = regionId + ":" + worldName + ":" + zone + ":" + instance;
        }
        return fullId;
    }

    public boolean isCollection() {
        return id.startsWith("@");
    }

    private void parseId() { // no need for sync, worst case double parse
        if (regionId != null) return;
        var string = id;
        if (string.startsWith("@")) {
            // Collection ID
            var parts = string.split(":", 3); // one more for garbage
            regionId = parts[0];
            worldName = parts[1];
            zone = "";
            instance = "";
            return;
        }
        var parts = string.split(":", 5); // one more for garbage
        regionId = parts[0];
        worldName = parts[1];
        zone = parts.length > 2 ? parts[2] : "";
        instance = parts.length > 3 ? parts[3] : "";
        // normalize id to reduced canonical form (strip trailing empty colons)
        int len = id.length();
        while (len > 0 && id.charAt(len - 1) == ':') len--;
        if (len < id.length()) id = id.substring(0, len);
    }

    @Override
    public String toString() {
        return getId();
    }

    public static Optional<WorldId> of(String first, String second) {
        return of(first + ":" + second);
    }

    public static Optional<WorldId> of(String id) {
        if (!validate(id)) return Optional.empty();
        return Optional.of(new WorldId(id));
    }

    public static boolean validate(String id) {
        if (id == null || id.isBlank()) return false;
        if (id.length() < 3) return false;
        if (id.startsWith("@")) {
            // Collection ID
            return id.matches("^@[a-zA-Z0-9_\\-]{1,64}:[a-zA-Z0-9_\\-]{1,64}$");
        }
        // Every part is a string 'a-zA-Z0-9_-' from 1 to 64 characters.
        // format: regionId:worldName[:zone[:instance]] where zone can be empty
        return id.matches(
                "^[a-zA-Z0-9_\\-]{1,64}:[a-zA-Z0-9_\\-]{1,64}(:[a-zA-Z0-9_\\-]{0,64}(:[a-zA-Z0-9_\\-]{0,64})?)?$");
    }

    public boolean isMain() {
        parseId();
        return zone.isEmpty() && instance.isEmpty();
    }

    public boolean isInstance() {
        parseId();
        return !instance.isEmpty();
    }

    public boolean isZone() {
        parseId();
        return !zone.isEmpty();
    }

    // base means main or zone but not instance
    public boolean isBase() {
        parseId();
        return instance.isEmpty();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        WorldId other = (WorldId) o;
        return getId().equals(other.getId());
    }

    @Override
    public int hashCode() {
        return getId().hashCode();
    }

    @Override
    public int compareTo(WorldId o) {
        return this.getId().compareTo(o.getId());
    }

    public WorldId toBaseWorldId() {
        parseId();
        if (instance.isEmpty()) return this;
        String result = regionId + ":" + worldName;
        if (!zone.isEmpty()) result += ":" + zone;
        return new WorldId(result);
    }

    /**
     * Creates a new WorldId with the given instance identifier.
     * If this WorldId already has an instance, it will be replaced.
     *
     * @param instanceId The instance identifier to add
     * @return A new WorldId with the instance part set
     */
    public WorldId toWorldWithInstance(String instanceId) {
        if (instanceId == null || instanceId.isBlank()) {
            throw new IllegalArgumentException("instanceId cannot be null or blank");
        }
        parseId();
        return new WorldId(regionId + ":" + worldName + ":" + zone + ":" + instanceId);
    }

    /**
     * Converts this WorldId to its corresponding region collection WorldId.
     * The region collection is shared across all worlds in the same region.
     * This is used for region-scoped entities like ItemTypes.
     *
     * @return WorldId for the region collection (@region:regionId)
     */
    public WorldId toRegionCollection() {
        parseId();
        if (isCollection()) {
            if (isSharedCollection())
                throw new IllegalStateException("Shared collection cannot be converted to region collection: " + id);
            return this;
        }
        return WorldId.of(COLLECTION_REGION, regionId)
                .orElseThrow(() -> new IllegalArgumentException("Invalid region worldId: " + regionId));
    }

    /**
     * Converts this WorldId to its corresponding region collection WorldId.
     * If the WorldId is already a collection, it will be returned as is.
     * Even if it is another collection type (e.g. public or shared), it will be returned as is.
     *
     * @return WorldId for the region collection (@region:regionId)
     */
    public WorldId toCollection() {
        parseId();
        if (isCollection()) {
            return this;
        }
        return WorldId.of(COLLECTION_REGION, regionId)
                .orElseThrow(() -> new IllegalArgumentException("Invalid region worldId: " + regionId));
    }

    public WorldId toMainWorld() {
        parseId();
        return new WorldId(regionId + ":" + worldName);
    }

    /**
     * Returns the main instance WorldId: regionId:worldName::instance.
     * If this is a zone instance (regionId:worldName:zone:instance),
     * the zone is stripped to get the main instance (regionId:worldName::instance).
     * If this is already a main instance or has no instance, returns this.
     *
     * Returns always all parts.
     *
     * @return Main instance WorldId (regionId:worldName::instance), or this if not an instance
     */
    public WorldId getFullMainInstance() {
        parseId();
        return new WorldId(regionId + ":" + worldName + "::" + instance);
    }

    /**
     * Returns the main instance WorldId: regionId:worldName::instance.
     * If this is a zone instance (regionId:worldName:zone:instance),
     * the zone is stripped to get the main instance (regionId:worldName::instance).
     * If this is already a main instance or has no instance, returns this.
     *
     * @return Main instance WorldId (regionId:worldName::instance), or this if not an instance
     */
    public WorldId getMainInstance() {
        parseId();
        if (instance.isEmpty()) return this;
        return new WorldId(regionId + ":" + worldName + "::" + instance);
    }

    /**
     * The same world or instance in one of the zones, e.g. "ymir:Mist:cave:abc" for "ymir:Mist::abc" and "cave".
     *
     * @param zone name of the zone, blank for the main world
     */
    public WorldId inZone(String zone) {
        parseId();
        return new WorldId(regionId + ":" + worldName + ":" + (zone == null ? "" : zone) + ":" + instance);
    }

    /** True if both are the same world, zones and instances of it included. */
    public boolean isSameMainWorld(WorldId other) {
        return other != null && toMainWorld().equals(other.toMainWorld());
    }

    public String getCollectionRegion() {
        parseId();
        if (isRegionCollection() || isPublicRegion()) return worldName;
        if (isCollection()) return null;
        return regionId;
    }

    public boolean isInstanceOrZone() {
        return isInstance() || isZone();
    }

    public boolean isRegionCollection() {
        return id.startsWith(COLLECTION_REGION + ":");
    }

    public boolean isSharedCollection() {
        return id.startsWith(COLLECTION_SHARED + ":");
    }

    public boolean isPublicRegion() {
        return id.startsWith(COLLECTION_PUBLIC + ":");
    }

    /**
     * Checks if this WorldId matches the given base worldId (stripped format without trailing colons).
     * Compares against this id AND against toBaseWorldId().getId().
     * Use for comparisons where the other side uses getId() (e.g., BroadcastService listeners).
     *
     * @param otherWorldId Base worldId string (e.g., "earth616:westview")
     * @return true if this WorldId matches
     */
    public boolean matchesBaseWorld(String otherWorldId) {
        parseId();
        if (getId().equals(otherWorldId)) return true;
        return toBaseWorldId().getId().equals(otherWorldId);
    }

    /**
     * Checks if this WorldId matches the given full worldId (with trailing colons).
     * Compares against this fullId AND against getFullBaseId().
     * Use for comparisons where the other side uses getFullId() (e.g., Redis topics).
     *
     * @param otherWorldId Full worldId string (e.g., "earth616:westview::")
     * @return true if this WorldId matches
     */
    public boolean matchesFullWorld(String otherWorldId) {
        parseId();
        if (getFullId().equals(otherWorldId)) return true;
        return getFullBaseId().equals(otherWorldId);
    }

    /**
     * Returns the full base worldId (without instance suffix for editor instances).
     * For editor instances, returns the base worldId so messages go to the
     * shared base world channel (editors work on base world data).
     * For all other WorldIds, returns the regular id.
     *
     * @return base worldId for editor instances, otherwise this worldId
     */
    public String getFullBaseId() {
        parseId();
        return regionId + ":" + worldName + ":" + zone + ":";
    }

    /**
     * Check if this is a synthetic editor instance.
     * Editor instances use the format "e-N" where N is the epoch number (e.g. "e-0", "e-2").
     * They operate on base world data without COW.
     *
     * @return true if this is a synthetic editor instance
     */
    public boolean isEditorInstance() {
        parseId();
        if (instance.isEmpty()) return false;
        return instance.startsWith("e-") && instance.length() > 2;
    }

    /**
     * Don't use this method if not absolutely necessary.
     * Use instanceService.findByInstanceIdWithValidation(worldId.getId())
     *       .map(WWorldInstance::getEpoch)
     *       .orElse(0);
     *  instead this is generic for editor and player instances.
     *
     * Get the epoch number from a synthetic editor instance.
     * Only valid when {@link #isEditorInstance()} returns true.
     *
     * @return epoch number extracted from instance ID (e.g. "e-2" -> 2)
     * @throws NumberFormatException if instance ID is not a valid editor instance
     */
    public int getEditorEpoch() {
        parseId();
        return Integer.parseInt(instance.substring(2));
    }
}
