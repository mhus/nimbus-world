package de.mhus.nimbus.world.player.ws.handlers;

import de.mhus.nimbus.generated.network.messages.ChunkDataTransferObject;
import de.mhus.nimbus.world.player.session.PlayerSession;
import de.mhus.nimbus.world.player.ws.NetworkMessage;
import de.mhus.nimbus.world.shared.world.WChunkService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.TextMessage;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;

/**
 * Handles chunk query messages from clients.
 * Message type: "c.q"
 *
 * Clients request specific chunks to be sent.
 * Server responds with chunk data via "c.u" (chunk update) message.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class ChunkQueryHandler implements MessageHandler {

    private final ObjectMapper objectMapper;
    private final WChunkService chunkService;

    @Override
    public String getMessageType() {
        return "c.q";
    }

    @Override
    public void handle(PlayerSession session, NetworkMessage message) throws Exception {
        if (!session.isAuthenticated()) {
            log.warn(
                    "Chunk query from unauthenticated session: {}",
                    session.getWebSocketSession().getId());
            return;
        }

        JsonNode data = message.getD();

        if (!data.has("c") || !data.get("c").isArray()) {
            log.warn("Invalid chunk query: missing 'c' array");
            return;
        }

        // Extract requested chunks
        JsonNode chunksArray = data.get("c");
        if (chunksArray.size() > ChunkRequestLimit.MAX_CHUNKS) {
            log.warn(
                    "Chunk query for {} chunks refused: session={}",
                    chunksArray.size(),
                    session.getWebSocketSession().getId());
            return;
        }
        ArrayNode responseChunks = objectMapper.createArrayNode();

        for (JsonNode chunkNode : chunksArray) {
            int cx = chunkNode.has("x") ? chunkNode.get("x").asInt() : 0;
            int cz = chunkNode.has("z") ? chunkNode.get("z").asInt() : 0;

            // Load chunk entity first
            String chunkKey = cx + ":" + cz;
            var chunkOpt = chunkService.find(session.getWorldId(), chunkKey, session.getEpoch());

            ChunkDataTransferObject dto;
            if (chunkOpt.isPresent()) {
                // Convert stored chunk to transfer object (uses compressed storage if available)
                dto = chunkService.toTransferObject(session.getWorldId(), chunkOpt.get(), session.getEpoch());
                log.trace(
                        "Loaded chunk: cx={}, cz={}, worldId={}, compressed={}",
                        cx,
                        cz,
                        session.getWorldId(),
                        chunkOpt.get().isCompressed());
            } else {
                // Generate default chunk on-the-fly without saving to DB
                var chunkData = chunkService.loadChunkData(session.getWorldId(), chunkKey, true, session.getEpoch());
                if (chunkData.isEmpty()) {
                    log.debug("Chunk not found and could not generate: cx={}, cz={}", cx, cz);
                    continue;
                }
                dto = chunkService.chunkDataToTransferObject(session.getWorldId(), chunkData.get(), session.getEpoch());
                log.trace("Generated default chunk on-the-fly: cx={}, cz={}, worldId={}", cx, cz, session.getWorldId());
            }

            if (dto != null) {
                responseChunks.add(objectMapper.valueToTree(dto));
            }
        }

        // Send chunk update response
        if (responseChunks.size() > 0) {
            NetworkMessage response = NetworkMessage.builder()
                    .t("c.u") // Chunk update message type
                    .d(responseChunks)
                    .build();

            String json = objectMapper.writeValueAsString(response);
            session.sendMessage(new TextMessage(json));

            log.debug(
                    "Sent {} chunks to session={}",
                    responseChunks.size(),
                    session.getWebSocketSession().getId());
        }
    }
}
