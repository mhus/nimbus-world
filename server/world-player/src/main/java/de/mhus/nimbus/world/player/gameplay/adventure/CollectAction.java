package de.mhus.nimbus.world.player.gameplay.adventure;

import de.mhus.nimbus.shared.types.PlayerId;
import de.mhus.nimbus.world.player.gameplay.AdventureData;
import de.mhus.nimbus.world.player.gameplay.AdventureGameplay;
import de.mhus.nimbus.world.player.gameplay.GameplayAction;
import de.mhus.nimbus.world.player.session.PlayerSession;
import de.mhus.nimbus.world.shared.layer.CollectRule;
import de.mhus.nimbus.world.shared.world.WEntity;
import de.mhus.nimbus.world.shared.world.WItem;
import de.mhus.nimbus.world.shared.world.WProgressService;
import java.util.Map;
import java.util.Random;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.JsonNode;

/**
 * GameplayAction for collecting rewards from blocks and entities.
 *
 * Server parameters (from block metadata / serverInfo):
 * - action=collect
 * - collectReward=probability:itemId:quantity[,...] (required), e.g. 100:wood:1,10:_gold_:5
 * - collectCooldown=&lt;seconds&gt; regrow time of the collected element (default: 0 = unlimited)
 * - collectStatus=&lt;status&gt; block status while the element is exhausted (default: empty)
 *
 * Cooldown handling for blocks: the collected block switches to the collect status and is
 * blocked for everybody in this world instance until world-life resets it. Additionally a
 * short per-player cooldown prevents click spamming. The claim and the cooldown entry are
 * written before the rewards, so a failing reward can never leave a block exhausted forever.
 * If nothing reached the player because the backpack was full, the claim is rolled back.
 *
 * Entities work the same way, but have no status: nobody can collect from them until the cooldown
 * is over. Dead ones hand out lootReward (default: collectReward) to each attacker, without a cooldown.
 */
@Slf4j
public class CollectAction implements GameplayAction {

    /** Entity action to collect from a dead entity, it hands out the loot */
    public static final String LOOT_ACTION = "loot";

    /** Per-player cooldown between two collect actions, prevents click spamming */
    private static final long PLAYER_COLLECT_COOLDOWN_MS = 1000;

    private final AdventureGameplay adventure;
    private final Random random = new Random();

    public CollectAction(AdventureGameplay adventure) {
        this.adventure = adventure;
    }

    @Override
    public boolean handleBlockAction(
            PlayerSession session,
            int x,
            int y,
            int z,
            String blockId,
            String groupId,
            String blockAction,
            JsonNode params,
            String userAction,
            String shortcutKey,
            Map<String, String> serverInfo) {
        if (shortcutKey != null) return false;
        if (session.getWorldId() == null) return false;
        String worldId = session.getWorldId().getId();
        var world = adventure.getWorldService().getByWorldId(worldId).orElse(null);
        if (world == null) {
            log.warn("World not found: {}", worldId);
            return false;
        }
        return collect(
                session,
                serverInfo,
                serverInfo.get(CollectRule.PARAM_REWARD),
                new CollectedBlock(
                        adventure.getProgressService(),
                        worldId,
                        world.getChunkKey(x, z),
                        x + "," + y + "," + z,
                        resolveCollectStatus(serverInfo)));
    }

    @Override
    public boolean handleEntityAction(
            PlayerSession session,
            WEntity entity,
            String userAction,
            String entityAction,
            String shortcutKey,
            JsonNode params) {
        if (shortcutKey != null) return false;
        if (entity == null || entity.getServer() == null) return false;
        Map<String, String> serverInfo = entity.getServer();
        String reward = serverInfo.get(CollectRule.PARAM_REWARD);
        if (LOOT_ACTION.equals(entityAction)) {
            // Each attacker gets something, no matter if it was collected before it died
            return collect(session, serverInfo, serverInfo.getOrDefault(CollectRule.PARAM_LOOT, reward), null);
        }
        if (session.getWorldId() == null) return false;
        return collect(
                session,
                serverInfo,
                reward,
                new CollectedEntity(
                        adventure.getProgressService(), session.getWorldId().getId(), entity.getName()));
    }

    @Override
    public boolean handleItemAction(PlayerSession session, WItem item, String itemAction, JsonNode params) {
        // Collect only via interact on blocks/entities
        return false;
    }

    @Override
    public boolean handlePlayerAction(
            PlayerSession session,
            String targetEntityId,
            String action,
            String shortcutKey,
            Long timestamp,
            JsonNode params) {
        // Collect only via interact on blocks/entities
        return false;
    }

    /**
     * Collect the configured rewards.
     *
     * @param rewardStr rewards to hand out
     * @param element   what is empty afterwards, null if it stays as it is
     */
    private boolean collect(
            PlayerSession session, Map<String, String> serverInfo, String rewardStr, CollectedElement element) {
        if (!(session.getGameplayData() instanceof AdventureData data)) return false;

        long now = System.currentTimeMillis();
        if (data.getNextCollectAllowed() > now) {
            log.debug(
                    "Collect on cooldown for player {} ({}ms remaining)",
                    session.getEntityId(),
                    data.getNextCollectAllowed() - now);
            return false;
        }

        if (rewardStr == null || rewardStr.isBlank()) {
            log.debug("No collectReward defined in server info");
            return false;
        }

        int cooldownSeconds = resolveCooldown(serverInfo);
        boolean exhausts = element != null && cooldownSeconds > 0;
        data.setNextCollectAllowed(now + PLAYER_COLLECT_COOLDOWN_MS);

        // Claim the element atomically, so two players never collect the same one twice
        if (exhausts && !element.claim(now, now + cooldownSeconds * 1000L)) {
            adventure.getClientService().sendNotification(session, 3, "", "Hier gibt es nichts mehr zu ernten", null);
            log.debug("Collect blocked, element exhausted: {}", element);
            return true;
        }

        RewardResult result = handOutRewards(session, data, rewardStr);

        // Nothing arrived because the backpack was full: give the element back instead of
        // exhausting it for everybody. A reward the player simply did not roll keeps it exhausted.
        if (exhausts && result.blockedByFullBackpack() && !result.granted()) {
            element.release();
            adventure.getClientService().sendNotification(session, 3, "", "Dein Rucksack ist voll", null);
            log.debug("Collect rolled back, backpack full: {}", element);
        }
        return true;
    }

    private static int resolveCooldown(Map<String, String> serverInfo) {
        String cooldown = serverInfo.get(CollectRule.PARAM_COOLDOWN);
        if (cooldown == null || cooldown.isBlank()) return 0;
        try {
            return Integer.parseInt(cooldown.trim());
        } catch (NumberFormatException e) {
            log.warn("Invalid collectCooldown value: {}", cooldown);
            return 0;
        }
    }

    /** Something that is empty for everybody in this world instance until its cooldown is over. */
    private interface CollectedElement {

        /** @return false if it is empty already */
        boolean claim(long now, long expiresAt);

        /** Undo the claim. */
        void release();
    }

    private record CollectedBlock(
            WProgressService progressService, String worldId, String chunkKey, String blockKey, String status)
            implements CollectedElement {

        @Override
        public boolean claim(long now, long expiresAt) {
            if (!progressService.claimBlockStatus(worldId, chunkKey, blockKey, status)) return false;
            // Store the cooldown before handing out any reward: from here on the block carries the
            // collect status, and without this entry world-life would never reset it again
            progressService.setBlockCooldown(worldId, chunkKey, blockKey, expiresAt, status);
            return true;
        }

        @Override
        public void release() {
            progressService.removeBlockCooldown(worldId, chunkKey, blockKey);
            progressService.claimRemoveBlockStatus(worldId, chunkKey, blockKey, status);
        }

        @Override
        public String toString() {
            return "block " + blockKey + " in " + worldId;
        }
    }

    private record CollectedEntity(WProgressService progressService, String worldId, String entityName)
            implements CollectedElement {

        @Override
        public boolean claim(long now, long expiresAt) {
            return progressService.claimEntityCooldown(worldId, entityName, now, expiresAt);
        }

        @Override
        public void release() {
            progressService.removeEntityCooldown(worldId, entityName);
        }

        @Override
        public String toString() {
            return "entity " + entityName + " in " + worldId;
        }
    }

    /**
     * Outcome of handing out the configured rewards.
     *
     * @param granted               at least one reward reached the player
     * @param blockedByFullBackpack at least one rolled reward was lost because the backpack was full
     */
    private record RewardResult(boolean granted, boolean blockedByFullBackpack) {}

    /**
     * Roll and hand out the configured rewards. Never throws - a reward that fails must not abort
     * the collect, the element is already claimed at this point.
     */
    private RewardResult handOutRewards(PlayerSession session, AdventureData data, String rewardStr) {
        boolean granted = false;
        boolean blockedByFullBackpack = false;

        for (String reward : rewardStr.split(",")) {
            String trimmed = reward.trim();
            if (trimmed.isEmpty()) continue;

            String[] parts = trimmed.split(":");
            if (parts.length != 3) {
                log.warn("Invalid collectReward entry '{}', expected probability:itemId:quantity", trimmed);
                continue;
            }

            try {
                int probability = Integer.parseInt(parts[0].trim());
                String itemId = parts[1].trim();
                int quantity = Integer.parseInt(parts[2].trim());

                if (random.nextInt(100) >= probability) continue;

                if (handleSyntheticReward(session, data, itemId, quantity)) {
                    granted = true;
                    log.info(
                            "Player {} collected synthetic {} x{} (probability {}%)",
                            session.getEntityId(), itemId, quantity, probability);
                } else if (adventure.getGameplayService().putIntoBackpack(session, itemId, quantity)) {
                    granted = true;
                    sendCollectNotification(session, itemId, quantity);
                    log.info(
                            "Player {} collected {} x{} (probability {}%)",
                            session.getEntityId(), itemId, quantity, probability);
                } else {
                    blockedByFullBackpack = true;
                    log.debug("Player {} backpack full, could not add {} x{}", session.getEntityId(), itemId, quantity);
                }
            } catch (NumberFormatException e) {
                log.warn("Invalid number in collectReward entry '{}': {}", trimmed, e.getMessage());
            } catch (Exception e) {
                log.error(
                        "Failed to hand out collectReward entry '{}' to player {}", trimmed, session.getEntityId(), e);
            }
        }

        return new RewardResult(granted, blockedByFullBackpack);
    }

    /**
     * Block status of an exhausted element, may be overridden per block via collectStatus.
     */
    private String resolveCollectStatus(Map<String, String> serverInfo) {
        String status = serverInfo.get(CollectRule.PARAM_STATUS);
        return status != null && !status.isBlank() ? status.trim() : CollectRule.EMPTY_STATUS;
    }

    private boolean handleSyntheticReward(PlayerSession session, AdventureData data, String itemId, int quantity) {
        String docId = data.getCachedCharacterDocId();
        if (docId == null) return false;

        switch (itemId) {
            case "_gold_" -> {
                String entityId = session.getEntityId();
                PlayerId playerId = entityId != null ? PlayerId.of(entityId).orElse(null) : null;
                if (playerId == null) return false;
                var userOpt = adventure.getUserService().getByUsername(playerId.getUserId());
                if (userOpt.isEmpty()) return false;
                adventure.getUserService().changeGold(userOpt.get().getId(), quantity);
                adventure
                        .getClientService()
                        .sendNotification(
                                session, 3, "", "+ " + quantity + " Gold", "n:textures/currencies/gold-coin.png");
                return true;
            }
            case "_silver_" -> {
                adventure.getCharacterService().changeSilver(docId, quantity);
                adventure
                        .getClientService()
                        .sendNotification(
                                session, 3, "", "+ " + quantity + " Silver", "n:textures/currencies/silver-coin.png");
                return true;
            }
            case "_exp_" -> {
                adventure.getCharacterService().addSkillExperience(docId, quantity);
                adventure
                        .getClientService()
                        .sendNotification(session, 3, "", "+ " + quantity + " Exp", "n:textures/actions/exp.png");
                return true;
            }
            case "_skill_" -> {
                adventure.getCharacterService().addSkillPoints(docId, quantity);
                adventure
                        .getClientService()
                        .sendNotification(session, 3, "", "+ " + quantity + " Skill", "n:textures/actions/skill.png");
                return true;
            }
            default -> {
                // Spell word learning: _spell_word_<wordName> e.g. _spell_word_fire
                if (itemId.startsWith("_spell_word_")) {
                    String wordName = itemId.substring("_spell_word_".length());
                    boolean learned = adventure.getCharacterService().learnSpellWord(docId, wordName);
                    if (learned) {
                        adventure
                                .getClientService()
                                .sendNotification(
                                        session,
                                        3,
                                        "",
                                        "Neues Zauberwort: " + wordName,
                                        "r:textures/items/enchanted_book.png");
                    } else {
                        adventure
                                .getClientService()
                                .sendNotification(session, 3, "", "Zauberwort bereits bekannt: " + wordName, null);
                    }
                    return true;
                }
                return false;
            }
        }
    }

    private void sendCollectNotification(PlayerSession session, String itemId, int quantity) {
        try {
            // Try cached items first, then fall back to DB
            WItem item = null;
            if (session.getGameplayData() instanceof AdventureData data && data.getCachedItems() != null) {
                item = data.getCachedItems().get(itemId);
            }
            if (item == null) {
                item = adventure
                        .getItemService()
                        .findByItemId(session.getWorldId(), itemId)
                        .orElse(null);
            }
            String title = item != null && item.getPublicData() != null
                    ? item.getPublicData().getTitle()
                    : itemId;
            String texture = item != null && item.getPublicData() != null
                    ? item.getPublicData().getTexture()
                    : null;
            adventure.getClientService().sendNotification(session, 3, "", "+ " + quantity + " " + title, texture);
        } catch (Exception e) {
            log.warn("Failed to send collect notification for {}: {}", itemId, e.getMessage());
        }
    }
}
