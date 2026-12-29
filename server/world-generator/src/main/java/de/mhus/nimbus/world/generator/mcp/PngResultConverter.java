package de.mhus.nimbus.world.generator.mcp;

import java.awt.image.BufferedImage;
import java.awt.image.RenderedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Type;
import java.util.Base64;
import javax.imageio.ImageIO;
import org.springframework.ai.tool.execution.ToolCallResultConverter;

/**
 * Returns an image as base64. The tool also needs the entry
 * spring.ai.mcp.server.tool-response-mime-type with image/png, so that it reaches the
 * client as an image instead of as text.
 */
public class PngResultConverter implements ToolCallResultConverter {

    @Override
    public String convert(Object result, Type returnType) {
        if (!(result instanceof RenderedImage image)) {
            throw new IllegalArgumentException("The tool must return a " + BufferedImage.class.getSimpleName());
        }
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        try {
            ImageIO.write(image, "png", png);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return Base64.getEncoder().encodeToString(png.toByteArray());
    }
}
