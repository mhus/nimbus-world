package de.mhus.nimbus.world.shared.world;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.shared.types.WorldId;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Update;

@ExtendWith(MockitoExtension.class)
class WChunkInfoEpochTest {

    private static final String WORLD = "earth:town";
    private static final String CHUNK = "1:2";

    @Mock
    private WChunkInfoRepository chunkInfoRepository;

    @Mock
    private MongoTemplate mongoTemplate;

    @InjectMocks
    private WChunkService service;

    @Test
    void replacesOnlyTheInfoOfItsEpochs() {
        WChunkInfo shared = info("shared", 0, 1);
        WChunkInfo later = info("later", 2);
        when(chunkInfoRepository.findAllByWorldIdAndChunk(WORLD, CHUNK)).thenReturn(List.of(shared, later));

        service.saveChunkInfo(WORLD, CHUNK, List.of(1), Map.of(), Map.of("1,2,3", "castle"));

        verify(mongoTemplate).updateFirst(any(), eq(new Update().set("epoches", List.of(0))), eq(WChunkInfo.class));
        verify(chunkInfoRepository, never()).delete(any());
    }

    @Test
    void removesAnInfoWithoutEpochs() {
        WChunkInfo old = info("old", 1);
        when(chunkInfoRepository.findAllByWorldIdAndChunk(WORLD, CHUNK)).thenReturn(List.of(old));

        service.saveChunkInfo(WORLD, CHUNK, List.of(0, 1), Map.of(), Map.of());

        verify(chunkInfoRepository).delete(old);
    }

    @Test
    void withoutEpochTheFirstOneIsMeant() {
        WChunkInfo later = info("later", 2);
        WChunkInfo base = info("base", 0, 1);
        when(chunkInfoRepository.findAllByWorldIdAndChunk(WORLD, CHUNK)).thenReturn(List.of(later, base));

        assertThat(service.getChunkInfo(WorldId.unchecked(WORLD), CHUNK)).contains(base);
    }

    private static WChunkInfo info(String id, Integer... epoches) {
        return WChunkInfo.builder().id(id).epoches(List.of(epoches)).build();
    }
}
