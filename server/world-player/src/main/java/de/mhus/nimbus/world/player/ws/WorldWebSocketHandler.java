package de.mhus.nimbus.world.player.ws;

import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.player.readiness.WebSocketSessionTracker;
import de.mhus.nimbus.world.player.session.PlayerSession;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

/**
 * Main WebSocket handler for world-player.
 * Manages connections and routes messages to appropriate handlers.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class WorldWebSocketHandler extends TextWebSocketHandler {

    private final WebSocketSessionTracker tracker;
    private final SessionManager sessionManager;
    private final MessageRouter messageRouter;

    @Value("${nimbus.websocket.message-size-limit:10485760}")
    private int messageSizeLimit; // default 10MB

    @Override
    public void afterConnectionEstablished(WebSocketSession webSocketSession) throws Exception {
        tracker.increment();

        // Allow large binary messages for compressed chunk data
        webSocketSession.setBinaryMessageSizeLimit(messageSizeLimit);
        webSocketSession.setTextMessageSizeLimit(messageSizeLimit);

        String worldId = extractWorldId(webSocketSession);
        log.info("WebSocket connection established: session={}, worldId={}", webSocketSession.getId(), worldId);

        // Create player session
        PlayerSession playerSession = sessionManager.createSession(webSocketSession);
        playerSession.setWorldId(WorldId.of(worldId).get());

        // Detect Safari from User-Agent to use base64 text transport for binary chunks
        // (Safari truncates large binary WebSocket frames due to WebKit fragmentation bugs)
        var headers = webSocketSession.getHandshakeHeaders();
        String userAgent = headers.getFirst("User-Agent");
        if (userAgent != null && userAgent.contains("Safari") && !userAgent.contains("Chrome")) {
            playerSession.setSafariClient(true);
            log.info(
                    "Safari client detected, using base64 text transport for chunks: session={}",
                    webSocketSession.getId());
        }
    }

    @Override
    protected void handleTextMessage(WebSocketSession webSocketSession, TextMessage message) throws Exception {
        // Get player session
        PlayerSession playerSession =
                sessionManager.getByWebSocketId(webSocketSession.getId()).orElse(null);

        if (playerSession == null) {
            log.warn("No session found for WebSocket: {}", webSocketSession.getId());
            webSocketSession.close(CloseStatus.SERVER_ERROR);
            return;
        }

        // Route message to appropriate handler
        messageRouter.route(playerSession, message);
    }

    @Override
    public void afterConnectionClosed(WebSocketSession webSocketSession, CloseStatus status) throws Exception {
        tracker.decrement();
        log.info("WebSocket connection closed: session={}, status={}", webSocketSession.getId(), status);

        // Remove session immediately. removeSession saves the state of the player, updates the Redis
        // status to CLOSED and notifies world-control exactly once.
        sessionManager.removeSession(webSocketSession.getId());
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) throws Exception {
        log.warn("WebSocket transport error: session={}", session.getId(), exception);
        // The session ends in afterConnectionClosed like any other, there the state of the player is saved
        if (session.isOpen()) {
            session.close(CloseStatus.SERVER_ERROR);
        }
    }

    private String extractWorldId(WebSocketSession session) {
        // Expected path: /player/ws/world/{worldId}
        if (session.getUri() == null) return "";
        String path = session.getUri().getPath();
        if (path == null) return "";
        String[] parts = path.split("/");
        if (parts.length >= 5) return parts[4];
        return "";
    }
}
