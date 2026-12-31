package de.mhus.nimbus.world.player.ws.redis;

import de.mhus.nimbus.world.player.service.ClientService;
import de.mhus.nimbus.world.player.session.PlayerSession;
import de.mhus.nimbus.world.player.ws.ChunkSenderService;
import de.mhus.nimbus.world.player.ws.ChunkSenderService.ChunkCoord;
import de.mhus.nimbus.world.player.ws.SessionManager;
import de.mhus.nimbus.world.shared.redis.WorldRedisMessagingService;
import de.mhus.nimbus.world.shared.world.EpochService;
import de.mhus.nimbus.world.shared.world.EpochSwitchMessage;
import de.mhus.nimbus.world.shared.world.WEpochMeta;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/**
 * Redis listener for epoch switch events.
 * When an epoch switch occurs, all sessions of the affected instance update their epoch
 * and resend all registered chunks to the client with the new epoch data.
 *
 * Redis channel: world:{baseWorldId}:epoch.switch
 * Message format: {"epoch": 1, "instanceId": "ymir:Mist::abc"}
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class EpochSwitchBroadcastListener {

    private static final String NOTIFICATION_OVERLAY_BIG = "20";

    private final WorldRedisMessagingService redisMessaging;
    private final SessionManager sessionManager;
    private final ChunkSenderService chunkSenderService;
    private final ClientService clientService;
    private final EpochService epochService;
    private final ObjectMapper objectMapper;

    private final Set<String> subscribedWorlds = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /**
     * Subscribe to epoch switch events for a specific world, those of a zone are the ones of its main world.
     * Thread-safe - can be called from multiple threads.
     */
    public void subscribeToWorld(String worldId) {
        // A zone goes on together with its main world
        String baseWorldId = de.mhus.nimbus.shared.types.WorldId.unchecked(worldId)
                .toMainWorld()
                .getId();

        if (subscribedWorlds.contains(baseWorldId)) {
            return;
        }

        synchronized (subscribedWorlds) {
            if (subscribedWorlds.contains(baseWorldId)) {
                return;
            }

            redisMessaging.subscribe(baseWorldId, EpochSwitchMessage.CHANNEL, (topic, message) -> {
                handleEpochSwitch(baseWorldId, message);
            });

            subscribedWorlds.add(baseWorldId);
            log.info("Subscribed to epoch switch events for world: {}", baseWorldId);
        }
    }

    /**
     * Handle incoming epoch switch event from Redis.
     * Updates the epoch of all sessions of the instance and resends their registered chunks.
     */
    private void handleEpochSwitch(String baseWorldId, String message) {
        try {
            EpochSwitchMessage epochSwitch = objectMapper.readValue(message, EpochSwitchMessage.class);
            String title = epochService
                    .find(baseWorldId, epochSwitch.epoch())
                    .map(WEpochMeta::getTitle)
                    .orElse(null);
            int updatedSessions = 0;
            for (PlayerSession session : sessionManager.getAllSessions().values()) {
                if (!session.isAuthenticated() || !epochSwitch.concerns(session.getWorldId())) continue;

                session.setEpoch(epochSwitch.epoch());
                updatedSessions++;

                // The client reloads WorldInfo (incl. worldStatus)
                sendReloadWorldConfigCommand(session);
                resendRegisteredChunks(session);
                // Title, sound and weather of the hex can be others now, they are looked up again
                session.setCurrentHex(null);
                if (StringUtils.isNotBlank(title)) {
                    clientService.sendCommand(
                            session, "notification", List.of(NOTIFICATION_OVERLAY_BIG, "null", title));
                }
            }
            log.info(
                    "Epoch switch: instance={}, epoch={}, sessions={}",
                    epochSwitch.instanceId(),
                    epochSwitch.epoch(),
                    updatedSessions);
        } catch (Exception e) {
            log.error("Failed to handle epoch switch from Redis: {}", message, e);
        }
    }

    /**
     * Send reloadWorldConfig server command to client.
     * This triggers the client to reload WorldInfo (including updated worldStatus for the new epoch)
     * before chunks arrive, so block rendering uses the correct status.
     */
    private void sendReloadWorldConfigCommand(PlayerSession session) {
        var commandData = objectMapper.createObjectNode();
        commandData.put("cmd", "reloadWorldConfig");
        commandData.put("oneway", true);
        clientService.sendCommand(session, "reloadWorldConfig", commandData);
        log.debug("Sent reloadWorldConfig command to session {}", session.getSessionId());
    }

    /**
     * Resend all registered chunks for a session.
     * Called after epoch switch to ensure client receives chunks with new epoch data.
     */
    private void resendRegisteredChunks(PlayerSession session) {
        Set<String> registeredChunks = session.getRegisteredChunks();
        if (registeredChunks.isEmpty()) {
            return;
        }

        List<ChunkCoord> chunks = new ArrayList<>();
        for (String chunkKey : registeredChunks) {
            String[] parts = chunkKey.split(":");
            if (parts.length == 2) {
                chunks.add(new ChunkCoord(Integer.parseInt(parts[0]), Integer.parseInt(parts[1])));
            }
        }

        if (!chunks.isEmpty()) {
            chunkSenderService.sendChunksAsync(session, chunks);
            log.debug(
                    "Scheduled resend of {} chunks for session {} after epoch switch",
                    chunks.size(),
                    session.getSessionId());
        }
    }
}
