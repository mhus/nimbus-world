package de.mhus.nimbus.world.generator.mcp.tools;

import de.mhus.nimbus.generated.types.Shape;
import de.mhus.nimbus.generated.types.TextureKey;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.generator.mcp.McpToolBean;
import de.mhus.nimbus.world.generator.mcp.McpToolException;
import de.mhus.nimbus.world.generator.mcp.McpWorkspaceService;
import de.mhus.nimbus.world.generator.mcp.PngResultConverter;
import de.mhus.nimbus.world.generator.mcp.dto.AudioImport;
import de.mhus.nimbus.world.generator.mcp.dto.BlockStateRequest;
import de.mhus.nimbus.world.generator.mcp.dto.BlockTypeRequest;
import de.mhus.nimbus.world.generator.mcp.dto.TextureImport;
import de.mhus.nimbus.world.generator.mcp.dto.TextureRequest;
import de.mhus.nimbus.world.generator.texture.TextureGeneratorService;
import de.mhus.nimbus.world.generator.texture.TextureSheet;
import de.mhus.nimbus.world.shared.world.AudioLibraryService;
import de.mhus.nimbus.world.shared.world.BlockTypeLibraryService;
import de.mhus.nimbus.world.shared.world.BlockTypeLibraryService.Box;
import de.mhus.nimbus.world.shared.world.BlockTypeLibraryService.Definition;
import de.mhus.nimbus.world.shared.world.BlockTypeLibraryService.State;
import de.mhus.nimbus.world.shared.world.BlockTypeLibraryService.Texture;
import de.mhus.nimbus.world.shared.world.BlockTypeLibraryService.Wind;
import de.mhus.nimbus.world.shared.world.SAsset;
import de.mhus.nimbus.world.shared.world.SAssetService;
import de.mhus.nimbus.world.shared.world.TextureLibraryService;
import de.mhus.nimbus.world.shared.world.TextureLibraryService.Origin;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

/** Block types and textures of a collection, by default the one of the region. */
@Component
@RequiredArgsConstructor
public class LibraryTools implements McpToolBean {

    private static final String CREATED_BY = "mcp";
    private static final int DEFAULT_LIMIT = 50;
    private static final int MAX_LIMIT = 200;
    private static final int MAX_TILES = 100;
    private static final int DEFAULT_SIZE = 16;
    private static final int BOX_VALUES = 6;

    private static final String LIBRARY = "Collection, e.g. '@region:ymir' or '@shared:mc'";
    private static final String SOURCE = "URL of the origin";
    private static final String LICENSE = "License, e.g. 'CC BY-SA 4.0'";

    private final BlockTypeLibraryService blockTypeService;
    private final TextureLibraryService textureService;
    private final AudioLibraryService audioService;
    private final TextureGeneratorService generatorService;
    private final SAssetService assetService;
    private final McpWorkspaceService workspaceService;

    @Tool(
            name = "block_type_list",
            description = "List block types of the library with shape, textures and physics of their default status.")
    public BlockTypeLibraryService.Listing listBlockTypes(
            @ToolParam(description = LIBRARY) String library,
            @ToolParam(description = "Part of the name", required = false) String query,
            @ToolParam(description = "Only this shape", required = false) Shape shape,
            @ToolParam(description = "Skip this many", required = false) Integer offset,
            @ToolParam(description = "Default 50, max 200", required = false) Integer limit) {
        return blockTypeService.list(
                library(library),
                query,
                shape,
                offset == null ? 0 : offset,
                limit == null ? DEFAULT_LIMIT : Math.clamp(limit, 1, MAX_LIMIT));
    }

    @Tool(
            name = "block_type_save",
            description =
                    "Create or change block types of the library, seen in all worlds that use them. Omitted values are kept, textures are replaced as a whole. A new one needs name, shape and textures. Nothing is saved if one is invalid.")
    public BlockTypeLibraryService.SaveResult saveBlockTypes(
            @ToolParam(description = LIBRARY) String library,
            @ToolParam(description = "Block types to create or change") List<BlockTypeRequest> blockTypes,
            @ToolParam(description = "true to only check them", required = false) Boolean preview) {
        return blockTypeService.save(
                library(library),
                blockTypes.stream().map(LibraryTools::toDefinition).toList(),
                Boolean.TRUE.equals(preview));
    }

    @Tool(
            name = "texture_sheet",
            resultConverter = PngResultConverter.class,
            description =
                    "Show textures side by side as an image, a red frame marks a missing one. Pass block types to see the textures they use, or paths, or a query for paths. At most 100.")
    public BufferedImage showTextures(
            @ToolParam(description = LIBRARY) String library,
            @ToolParam(description = "Names of block types", required = false) List<String> blockTypes,
            @ToolParam(description = "Paths of textures", required = false) List<String> paths,
            @ToolParam(description = "Part of the path", required = false) String query) {
        WorldId collection = library(library);
        Map<String, String> labels = new LinkedHashMap<>();
        for (String name : blockTypes == null ? List.<String>of() : blockTypes) {
            Definition definition = blockTypeService
                    .find(collection, name)
                    .orElseThrow(() -> new McpToolException("Block type not found: " + name));
            if (definition.textures() != null) {
                definition.textures().forEach((key, texture) -> labels.put(label(name, key), texture.path()));
            }
        }
        Stream.concat(
                        paths == null ? Stream.empty() : paths.stream(),
                        StringUtils.isBlank(query)
                                ? Stream.empty()
                                : assetService.searchAssets(collection, query, "png", 0, MAX_TILES).assets().stream()
                                        .map(SAsset::getPath))
                .forEach(path -> labels.put(
                        StringUtils.removeEnd(StringUtils.substringAfterLast("/" + path, "/"), ".png") + " " + path,
                        path));
        if (labels.isEmpty()) {
            throw new McpToolException("No textures found, pass blockTypes, paths or query");
        }
        return TextureSheet.draw(labels.entrySet().stream()
                .limit(MAX_TILES)
                .map(entry -> new TextureSheet.Tile(
                        entry.getKey(),
                        textureService.findImage(collection, entry.getValue()).orElse(null)))
                .toList());
    }

    @Tool(
            name = "texture_import",
            description =
                    "Import PNG files from a folder of the server into the library. Only textures whose license allows it: origin, author and license are stored with each texture.")
    public Map<String, Object> importTextures(
            @ToolParam(description = LIBRARY) String library,
            @ToolParam(description = "Absolute path of the folder") String folder,
            @ToolParam(description = "Files to import") List<TextureImport> textures,
            @ToolParam(description = SOURCE) String source,
            @ToolParam(description = "Author") String author,
            @ToolParam(description = LICENSE) String license,
            @ToolParam(description = "Replace existing textures, default false", required = false) Boolean overwrite) {
        WorldId collection = library(library);
        Origin origin = new Origin(source, author, license);
        Map<String, byte[]> contents = new LinkedHashMap<>();
        textures.forEach(texture -> contents.put(texture.path(), read(folder, texture.file())));
        requireNew(collection, contents.keySet(), overwrite);
        contents.forEach((path, content) -> textureService.store(
                collection, path, content, origin, Map.of(), Boolean.TRUE.equals(overwrite), CREATED_BY));
        return Map.of("imported", contents.size());
    }

    @Tool(
            name = "audio_import",
            description =
                    "Import sounds or music from a folder of the server into the library. Only files whose license allows it: origin, author and license are stored with each sound. Use hex_audio_set to play them, with the prefix 'r:' for the region.")
    public Map<String, Object> importAudio(
            @ToolParam(description = LIBRARY) String library,
            @ToolParam(description = "Absolute path of the folder") String folder,
            @ToolParam(description = "Files to import") List<AudioImport> sounds,
            @ToolParam(description = SOURCE) String source,
            @ToolParam(description = "Author") String author,
            @ToolParam(description = LICENSE) String license,
            @ToolParam(description = "Replace existing sounds, default false", required = false) Boolean overwrite) {
        WorldId collection = library(library);
        Origin origin = new Origin(source, author, license);
        Map<AudioImport, byte[]> contents = new LinkedHashMap<>();
        sounds.forEach(sound -> contents.put(sound, read(folder, sound.file())));
        requireNew(collection, sounds.stream().map(AudioImport::path).toList(), overwrite);
        contents.forEach((sound, content) -> audioService.store(
                collection,
                sound.path(),
                content,
                origin,
                sound.description(),
                Boolean.TRUE.equals(overwrite),
                CREATED_BY));
        return Map.of("imported", contents.size());
    }

    private static byte[] read(String folder, String name) {
        Path root = Path.of(folder).normalize();
        Path file = root.resolve(name).normalize();
        if (!file.startsWith(root) || !Files.isRegularFile(file)) {
            throw new McpToolException("File not found in the folder: " + name);
        }
        try {
            return Files.readAllBytes(file);
        } catch (IOException e) {
            throw new McpToolException("Cannot read " + file, e);
        }
    }

    private void requireNew(WorldId collection, Collection<String> paths, Boolean overwrite) {
        if (Boolean.TRUE.equals(overwrite)) {
            return;
        }
        List<String> existing = paths.stream()
                .filter(path -> assetService.findByPath(collection, path).isPresent())
                .toList();
        if (!existing.isEmpty()) {
            throw new McpToolException("Nothing was imported, these exist already: " + String.join(", ", existing));
        }
    }

    @Tool(
            name = "texture_set_origin",
            description = "Set origin, author and license of existing textures or other assets of the library.")
    public Map<String, Object> setOrigin(
            @ToolParam(description = LIBRARY) String library,
            @ToolParam(description = "Paths of the assets") List<String> paths,
            @ToolParam(description = SOURCE) String source,
            @ToolParam(description = "Author") String author,
            @ToolParam(description = LICENSE) String license) {
        return Map.of(
                "changed", textureService.setOrigin(library(library), paths, new Origin(source, author, license)));
    }

    @Tool(
            name = "texture_generate",
            description =
                    "Generate a texture with an AI model and reduce it to pixel art, each call costs money. Look for an existing one with texture_sheet first. The style is added to the prompt. Check the result with texture_sheet.")
    public Map<String, Object> generateTexture(
            @ToolParam(description = LIBRARY) String library,
            @ToolParam(description = "Asset path to store it at, ends with .png") String path,
            @ToolParam(description = "What it shows, with material, colors and pattern") String prompt,
            @ToolParam(description = "true for an object like a plant instead of a seamless surface", required = false)
                    Boolean transparent,
            @ToolParam(description = "Edge length in pixels, default 16", required = false) Integer size,
            @ToolParam(description = "Model, e.g. 'openrouter:openai/gpt-image-2.6-flare'", required = false)
                    String model,
            @ToolParam(description = "Replace an existing texture, default false", required = false)
                    Boolean overwrite) {
        SAsset asset = generatorService.generate(
                library(library),
                TextureGeneratorService.Request.builder()
                        .path(path)
                        .prompt(prompt)
                        .model(model)
                        .transparent(Boolean.TRUE.equals(transparent))
                        .size(Objects.requireNonNullElse(size, DEFAULT_SIZE))
                        .overwrite(Boolean.TRUE.equals(overwrite))
                        .build(),
                CREATED_BY);
        return Map.of("path", asset.getPath(), "library", asset.getWorldId());
    }

    private static Definition toDefinition(BlockTypeRequest request) {
        return Definition.builder()
                .name(request.name())
                .title(request.title())
                .type(request.type())
                .shape(request.shape())
                .textures(request.textures() == null ? null : toTextures(request.textures()))
                .box(request.box() == null ? null : toBox(request.name(), request.box()))
                .openBox(request.openBox() == null ? null : toBox(request.name(), request.openBox()))
                .solid(request.solid())
                .autoClimbable(request.autoClimbable())
                .climbable(request.climbable())
                .light(request.light())
                .lightColor(request.lightColor())
                .wind(
                        request.wind() == null
                                ? null
                                : new Wind(
                                        request.wind().leafiness(),
                                        request.wind().stability()))
                .states(request.states() == null ? null : toStates(request.name(), request.states()))
                .build();
    }

    private static Map<String, State> toStates(String name, Map<String, BlockStateRequest> requests) {
        Map<String, State> states = new LinkedHashMap<>();
        requests.forEach((status, state) -> states.put(
                status,
                new State(
                        state.shape(),
                        state.textures() == null ? null : toTextures(state.textures()),
                        state.box() == null ? null : toBox(name, state.box()),
                        state.solid())));
        return states;
    }

    private static Map<TextureKey, Texture> toTextures(Map<TextureKey, TextureRequest> requests) {
        Map<TextureKey, Texture> textures = new LinkedHashMap<>();
        requests.forEach((key, texture) -> textures.put(
                key,
                new Texture(
                        texture.path(),
                        texture.transparency(),
                        texture.twoSided(),
                        texture.opacity(),
                        texture.color())));
        return textures;
    }

    private static Box toBox(String name, List<Double> box) {
        if (box.size() != BOX_VALUES) {
            throw new McpToolException(name + ": box needs x1, y1, z1, x2, y2, z2");
        }
        return new Box(box.get(0), box.get(1), box.get(2), box.get(3), box.get(4), box.get(5));
    }

    private WorldId library(String library) {
        return workspaceService.requireLibrary(library);
    }

    private static String label(String name, TextureKey key) {
        return key == TextureKey.ALL ? name : name + " " + key.name().toLowerCase(Locale.ROOT);
    }
}
