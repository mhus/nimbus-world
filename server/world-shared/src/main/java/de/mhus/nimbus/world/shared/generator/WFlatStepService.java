package de.mhus.nimbus.world.shared.generator;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/** Keeps the last steps of each flat. */
@Service
@RequiredArgsConstructor
public class WFlatStepService {

    static final int MAX_STEPS_PER_FLAT = 30;

    private final WFlatStepRepository repository;
    private final MongoTemplate mongoTemplate;
    private final ObjectMapper objectMapper;

    public record Step(String title, Instant changedAt) {}

    /** Remember the state before a step, and drop the oldest steps of the flat. */
    @Transactional
    public void record(WFlat flat, String title, WFlatState before) {
        repository.save(WFlatStep.builder()
                .worldId(flat.getWorldId())
                .flat(flat.getId())
                .title(title)
                .data(compress(before))
                .createdAt(Instant.now())
                .build());
        List<String> outdated = find(flat).stream()
                .skip(MAX_STEPS_PER_FLAT)
                .map(WFlatStep::getId)
                .toList();
        if (!outdated.isEmpty()) {
            repository.deleteAllById(outdated);
        }
    }

    /** Steps of a flat, latest first. */
    @Transactional(readOnly = true)
    public List<Step> findSteps(WFlat flat) {
        return find(flat).stream()
                .map(step -> new Step(step.getTitle(), step.getCreatedAt()))
                .toList();
    }

    /**
     * Put the flat back to the state before its latest step. The caller stores the flat.
     *
     * @return the undone step, empty if there is none
     */
    @Transactional
    public Optional<Step> undo(WFlat flat) {
        return repository
                .findFirstByFlatOrderByCreatedAtDescIdDesc(flat.getId())
                .map(step -> {
                    flat.restore(decompress(step.getData()));
                    repository.delete(step);
                    return new Step(step.getTitle(), step.getCreatedAt());
                });
    }

    @Transactional
    public void deleteByFlat(String flat) {
        repository.deleteByFlat(flat);
    }

    @Transactional
    public void deleteByWorldId(String worldId) {
        repository.deleteByWorldId(worldId);
    }

    private List<WFlatStep> find(WFlat flat) {
        Query query = new Query(Criteria.where("flat").is(flat.getId()))
                .with(Sort.by(Sort.Direction.DESC, "createdAt", "id"));
        query.fields().exclude("data");
        return mongoTemplate.find(query, WFlatStep.class);
    }

    private byte[] compress(WFlatState state) {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(buffer)) {
            gzip.write(objectMapper.writeValueAsBytes(state));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return buffer.toByteArray();
    }

    private WFlatState decompress(byte[] data) {
        try (GZIPInputStream gzip = new GZIPInputStream(new ByteArrayInputStream(data))) {
            return objectMapper.readValue(gzip, WFlatState.class);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
