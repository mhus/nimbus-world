package de.mhus.nimbus.world.shared.world;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import de.mhus.nimbus.generated.types.Block;
import de.mhus.nimbus.generated.types.ChunkData;
import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.generated.types.WorldInfo;
import de.mhus.nimbus.shared.storage.StorageService;
import de.mhus.nimbus.shared.types.SchemaVersion;
import de.mhus.nimbus.shared.types.WorldId;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.ObjectMapper;

@ExtendWith(MockitoExtension.class)
class WChunkServiceCompressionTest {

    @Mock
    private WChunkRepository repository;

    @Mock
    private StorageService storageService;

    @Mock
    private WWorldService worldService;

    @Mock
    private WItemPositionService itemRegistryService;

    @Mock
    private WChunkInfoRepository chunkInfoRepository;

    @Spy
    @InjectMocks
    private WChunkService chunkService;

    private ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        // Set compression enabled by default
        ReflectionTestUtils.setField(chunkService, "compressionEnabled", true);

        WWorld world = WWorld.builder()
                .id("test-region:test-world")
                .regionId("test-region")
                .publicData(WorldInfo.builder()
                        .title("Test World")
                        .hexGridSize(400)
                        .chunkSize(32)
                        .build())
                .build();
        lenient().when(worldService.getByWorldId("test-region:test-world")).thenReturn(Optional.of(world));
        lenient().when(worldService.getByWorldId(any(WorldId.class))).thenReturn(Optional.of(world));
    }

    @Test
    void replacedVersionsAreDeletedAfterTheNewOneIsSaved() {
        WorldId worldId = WorldId.unchecked("test-region:test-world");
        WChunk old = WChunk.builder().id("old").storageId("storage-old").build();
        when(repository.findAllByWorldIdAndChunk(worldId.getId(), "0:0")).thenReturn(List.of(old));
        when(storageService.store(anyString(), any(), anyString(), anyString(), any(InputStream.class)))
                .thenReturn(new StorageService.StorageInfo(
                        "storage-new", 1, new Date(), "test-world", "chunk/0:0", "WChunkStorage", null));

        chunkService.replaceChunkVersions(
                worldId, "0:0", List.of(new WChunkService.ChunkVersion(createTestChunkData(0, 0, 10), List.of(0, 1))));

        var order = inOrder(repository, storageService);
        order.verify(repository)
                .save(argThat((WChunk chunk) -> "storage-new".equals(chunk.getStorageId())
                        && chunk.getEpoches().equals(List.of(0, 1))));
        order.verify(repository).delete(old);
        order.verify(storageService).delete("storage-old");
    }

    @Test
    void testSaveAndLoadCompressedChunk() throws Exception {
        // Given: ChunkData with multiple blocks
        WorldId worldId = WorldId.unchecked("test-region:test-world");
        String chunkKey = "0:0";
        ChunkData chunkData = createTestChunkData(0, 0, 100);

        WChunk savedChunk = WChunk.builder()
                .worldId(worldId.getId())
                .chunk(chunkKey)
                .storageId("storage-123")
                .compressed(true)
                .build();

        // Mock repository
        when(repository.save(any(WChunk.class))).thenReturn(savedChunk);

        // Mock storage service - capture compressed data
        ByteArrayOutputStream capturedStream = new ByteArrayOutputStream();
        when(storageService.store(anyString(), any(), anyString(), anyString(), any(InputStream.class)))
                .thenAnswer(invocation -> {
                    InputStream inputStream = invocation.getArgument(4);
                    inputStream.transferTo(capturedStream);
                    return new StorageService.StorageInfo(
                            "storage-123",
                            capturedStream.size(),
                            new Date(),
                            "test-world",
                            "chunk/0:0",
                            "WChunkStorage",
                            SchemaVersion.create("1.0.1"));
                });

        // When: Save chunk
        WChunk result = chunkService.saveChunkWithEpoches(worldId, chunkKey, chunkData, List.of(0));

        // Then: Verify chunk is marked as compressed
        assertThat(result.isCompressed()).isTrue();

        // Verify data was compressed (should be smaller than JSON)
        String originalJson = objectMapper.writeValueAsString(chunkData);
        assertThat(capturedStream.size()).isLessThan(originalJson.length());

        // Verify we can decompress it back
        byte[] compressedData = capturedStream.toByteArray();
        try (GZIPInputStream gzipIn = new GZIPInputStream(new ByteArrayInputStream(compressedData))) {
            ChunkData decompressed = objectMapper.readValue(gzipIn, ChunkData.class);
            assertThat(decompressed.getCx()).isEqualTo(chunkData.getCx());
            assertThat(decompressed.getCz()).isEqualTo(chunkData.getCz());
            assertThat(decompressed.getBlocks()).hasSize(chunkData.getBlocks().size());
        }
    }

    @Test
    void testSaveAndLoadUncompressedChunk() throws Exception {
        // Given: Compression disabled
        ReflectionTestUtils.setField(chunkService, "compressionEnabled", false);

        WorldId worldId = WorldId.unchecked("test-region:test-world");
        String chunkKey = "1:1";
        ChunkData chunkData = createTestChunkData(1, 1, 50);

        WChunk savedChunk = WChunk.builder()
                .worldId(worldId.getId())
                .chunk(chunkKey)
                .storageId("storage-456")
                .compressed(false)
                .build();

        // Mock repository
        when(repository.save(any(WChunk.class))).thenReturn(savedChunk);

        // Mock storage service
        ByteArrayOutputStream capturedStream = new ByteArrayOutputStream();
        when(storageService.store(anyString(), any(), anyString(), anyString(), any(InputStream.class)))
                .thenAnswer(invocation -> {
                    InputStream inputStream = invocation.getArgument(4);
                    inputStream.transferTo(capturedStream);
                    return new StorageService.StorageInfo(
                            "storage-456",
                            capturedStream.size(),
                            new Date(),
                            "test-world",
                            "chunk/1:1",
                            "WChunkStorage",
                            SchemaVersion.create("1.0.1"));
                });

        // When: Save chunk
        WChunk result = chunkService.saveChunkWithEpoches(worldId, chunkKey, chunkData, List.of(0));

        // Then: Verify chunk is NOT compressed
        assertThat(result.isCompressed()).isFalse();

        // Verify data is plain JSON (not compressed)
        String originalJson = objectMapper.writeValueAsString(chunkData);
        assertThat(capturedStream.size()).isEqualTo(originalJson.getBytes("UTF-8").length);
    }

    @Test
    void testCompressionFlag() {
        // Given: Chunk data
        WorldId worldId = WorldId.unchecked("test-region:test-world");
        String chunkKey = "2:2";
        ChunkData chunkData = createTestChunkData(2, 2, 10);

        WChunk savedChunk = WChunk.builder()
                .worldId(worldId.getId())
                .chunk(chunkKey)
                .storageId("storage-789")
                .build();

        // Mock repository
        when(repository.save(any(WChunk.class))).thenAnswer(invocation -> {
            WChunk chunk = invocation.getArgument(0);
            assertThat(chunk.isCompressed()).isTrue(); // Should be set during save
            return chunk;
        });

        // Mock storage service
        when(storageService.store(anyString(), any(), anyString(), anyString(), any(InputStream.class)))
                .thenReturn(new StorageService.StorageInfo(
                        "storage-789",
                        1000,
                        new Date(),
                        "test-world",
                        "chunk/2:2",
                        "WChunkStorage",
                        SchemaVersion.create("1.0.1")));

        // When: Save chunk
        chunkService.saveChunkWithEpoches(worldId, chunkKey, chunkData, List.of(0));

        // Then: Verify save was called (assertion in mock answer)
        verify(repository, times(1)).save(any(WChunk.class));
    }

    @Test
    void testBackwardCompatibility() throws Exception {
        // Given: Old chunk without compression (compressed=false)
        WorldId worldId = WorldId.unchecked("test-region:test-world");
        String chunkKey = "3:3";
        ChunkData chunkData = createTestChunkData(3, 3, 20);

        WChunk oldChunk = WChunk.builder()
                .worldId(worldId.getId())
                .chunk(chunkKey)
                .storageId("storage-old")
                .compressed(false) // Old chunk
                .build();

        // Mock repository (getStream resolves the newest chunk across epochs)
        when(repository.findAllByWorldIdAndChunk(eq(worldId.getId()), eq(chunkKey)))
                .thenReturn(List.of(oldChunk));

        // Mock storage service - return uncompressed JSON
        String json = objectMapper.writeValueAsString(chunkData);
        ByteArrayInputStream jsonStream = new ByteArrayInputStream(json.getBytes("UTF-8"));
        when(storageService.load(eq("storage-old"))).thenReturn(jsonStream);

        // When: Load chunk via getStream
        InputStream stream = chunkService.getStream(worldId, chunkKey);

        // Then: Should get uncompressed stream (no GZIPInputStream wrapper)
        ChunkData loaded = objectMapper.readValue(stream, ChunkData.class);
        assertThat(loaded.getCx()).isEqualTo(chunkData.getCx());
        assertThat(loaded.getCz()).isEqualTo(chunkData.getCz());
        assertThat(loaded.getBlocks()).hasSize(chunkData.getBlocks().size());
    }

    @Test
    void testCompressionRatio() throws Exception {
        // Given: Large chunk with many blocks
        WorldId worldId = WorldId.unchecked("test-region:test-world");
        String chunkKey = "4:4";
        ChunkData chunkData = createTestChunkData(4, 4, 200);

        WChunk savedChunk = WChunk.builder()
                .worldId(worldId.getId())
                .chunk(chunkKey)
                .storageId("storage-big")
                .compressed(true)
                .build();

        // Mock repository
        when(repository.save(any(WChunk.class))).thenReturn(savedChunk);

        // Mock storage service - capture data
        ByteArrayOutputStream capturedStream = new ByteArrayOutputStream();
        when(storageService.store(anyString(), any(), anyString(), anyString(), any(InputStream.class)))
                .thenAnswer(invocation -> {
                    InputStream inputStream = invocation.getArgument(4);
                    inputStream.transferTo(capturedStream);
                    return new StorageService.StorageInfo(
                            "storage-big",
                            capturedStream.size(),
                            new Date(),
                            "test-world",
                            "chunk/4:4",
                            "WChunkStorage",
                            SchemaVersion.create("1.0.1"));
                });

        // When: Save chunk
        chunkService.saveChunkWithEpoches(worldId, chunkKey, chunkData, List.of(0));

        // Then: Verify compression ratio (expect >50% reduction)
        String originalJson = objectMapper.writeValueAsString(chunkData);
        int originalSize = originalJson.getBytes("UTF-8").length;
        int compressedSize = capturedStream.size();

        double compressionRatio = (double) compressedSize / originalSize;
        assertThat(compressionRatio).isLessThan(0.5); // At least 50% reduction
    }

    @Test
    void testGetCompressedStream() throws Exception {
        // Given: Compressed chunk in storage
        WorldId worldId = WorldId.unchecked("test-region:test-world");
        String chunkKey = "5:5";
        ChunkData chunkData = createTestChunkData(5, 5, 30);

        // Compress data manually
        String json = objectMapper.writeValueAsString(chunkData);
        ByteArrayOutputStream compressed = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(compressed)) {
            gzip.write(json.getBytes("UTF-8"));
        }

        WChunk chunk = WChunk.builder()
                .worldId(worldId.getId())
                .chunk(chunkKey)
                .storageId("storage-compressed")
                .compressed(true)
                .build();

        // Mock repository (getCompressedStream resolves the newest chunk across epochs)
        when(repository.findAllByWorldIdAndChunk(eq(worldId.getId()), eq(chunkKey)))
                .thenReturn(List.of(chunk));

        // Mock storage service - return compressed stream
        when(storageService.load(eq("storage-compressed")))
                .thenReturn(new ByteArrayInputStream(compressed.toByteArray()));

        // When: Get compressed stream (no decompression)
        InputStream rawStream = chunkService.getCompressedStream(worldId, chunkKey);

        // Then: Should get raw compressed data
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        rawStream.transferTo(output);

        // Manually decompress to verify it's valid compressed data
        try (GZIPInputStream gzipIn = new GZIPInputStream(new ByteArrayInputStream(output.toByteArray()))) {
            ChunkData decompressed = objectMapper.readValue(gzipIn, ChunkData.class);
            assertThat(decompressed.getCx()).isEqualTo(5);
            assertThat(decompressed.getCz()).isEqualTo(5);
        }
    }

    private ChunkData createTestChunkData(int cx, int cz, int blockCount) {
        ChunkData chunkData = new ChunkData();
        chunkData.setCx(cx);
        chunkData.setCz(cz);
        chunkData.setSize((byte) 32);

        List<Block> blocks = new ArrayList<>();
        for (int i = 0; i < blockCount; i++) {
            Block block = new Block();
            Vector3Int position = new Vector3Int();
            position.setX(cx * 32 + (i % 32));
            position.setY(i / 32);
            position.setZ(cz * 32 + (i / 32));
            block.setPosition(position);
            block.setBlockTypeId("stone");
            blocks.add(block);
        }
        chunkData.setBlocks(blocks);

        // Add height data
        Map<String, int[]> heightData = new HashMap<>();
        for (int i = 0; i < blockCount; i++) {
            int localX = i % 32;
            int localZ = i / 32;
            int worldX = cx * 32 + localX;
            int worldZ = cz * 32 + localZ;
            String key = worldX + "," + worldZ;
            heightData.put(key, new int[] {5, -1}); // [groundLevel, waterLevel (-1=none)]
        }
        chunkData.setHeightData(heightData);

        return chunkData;
    }
}
