package de.mhus.nimbus.world.ai.image.openrouter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import de.mhus.nimbus.world.ai.image.AiImage;
import de.mhus.nimbus.world.ai.image.AiImageException;
import de.mhus.nimbus.world.ai.image.AiImageOptions;
import de.mhus.nimbus.world.ai.model.SimpleRateLimiter;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class OpenRouterImageModelImplTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private HttpServer server;
    private String authorization;
    private JsonNode request;
    private int status = 200;
    private String response;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            authorization = exchange.getRequestHeaders().getFirst("Authorization");
            request = objectMapper.readTree(exchange.getRequestBody().readAllBytes());
            byte[] body = response.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    void requestsATransparentImageAndReadsIt() throws Exception {
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(4, 4, BufferedImage.TYPE_INT_ARGB), "png", png);
        response = "{\"data\":[{\"b64_json\":\""
                + Base64.getEncoder().encodeToString(png.toByteArray())
                + "\",\"media_type\":\"image/png\"}],\"usage\":{\"cost\":0.04}}";

        AiImage image = model(true).generate("a flower");

        assertThat(image.getBytes()).isEqualTo(png.toByteArray());
        assertThat(image.getWidth()).isEqualTo(4);
        assertThat(authorization).isEqualTo("Bearer test-key");
        assertThat(request.path("model").asString()).isEqualTo("vendor/model");
        assertThat(request.path("aspect_ratio").asString()).isEqualTo("1:1");
        assertThat(request.path("background").asString()).isEqualTo("transparent");
    }

    @Test
    void doesNotAskForABackgroundUnlessNeeded() {
        response = "{\"data\":[]}";

        assertThatThrownBy(() -> model(false).generate("stone"))
                .isInstanceOf(AiImageException.class)
                .hasMessageContaining("no image");
        assertThat(request.has("background")).isFalse();
    }

    @Test
    void reportsTheErrorOfTheServer() {
        status = 402;
        response = "Insufficient credits";

        assertThatThrownBy(() -> model(false).generate("stone"))
                .isInstanceOf(AiImageException.class)
                .hasMessageContaining("402")
                .hasMessageContaining("Insufficient credits");
    }

    private OpenRouterImageModelImpl model(boolean transparent) {
        return new OpenRouterImageModelImpl(
                "openrouter:vendor/model",
                "vendor/model",
                URI.create("http://localhost:" + server.getAddress().getPort() + "/"),
                "test-key",
                AiImageOptions.builder().transparentBackground(transparent).build(),
                objectMapper,
                new SimpleRateLimiter(100));
    }
}
