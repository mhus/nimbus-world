package de.mhus.nimbus.world.control.service.sync.impl;

import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.control.service.sync.ResourceSyncType;
import de.mhus.nimbus.world.control.service.sync.SyncDirectory;
import de.mhus.nimbus.world.control.service.sync.SyncDocuments;
import de.mhus.nimbus.world.control.service.sync.SyncTally;
import de.mhus.nimbus.world.shared.dto.ExternalResourceDTO;
import de.mhus.nimbus.world.shared.world.SAssetService;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;
import org.springframework.core.io.FileSystemResource;
import org.springframework.stereotype.Service;

/**
 * Import/export of assets, unique by path. Each asset has a file with its content and next to it
 * the metadata document with the suffix {@value #INFO_SUFFIX}.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class AssetResourceSyncType implements ResourceSyncType {

    private static final String DIRECTORY = "assets";
    private static final String INFO_SUFFIX = ".info.yaml";
    private static final String ID = "_id";
    private static final String PATH = "path";

    private final SAssetService assetService;
    private final SyncDocuments documents;

    @Override
    public String name() {
        return "asset";
    }

    @Override
    public ExportResult export(Path dataPath, WorldId worldId, boolean force, boolean removeOvertaken)
            throws IOException {
        SyncDirectory directory = new SyncDirectory(dataPath.resolve(DIRECTORY));
        Files.createDirectories(directory.root());
        SyncTally tally = new SyncTally();
        Set<String> exported = new HashSet<>();
        List<Document> assets = assetService.exportDocuments(worldId.getId()).stream()
                .sorted(Comparator.comparing(doc -> String.valueOf(doc.get(PATH))))
                .toList();

        for (Document asset : assets) {
            try {
                String path = pathOf(asset);
                Path info = directory.claim(List.of(path.split("/", -1)), INFO_SUFFIX);
                try (InputStream content = assetService.openDocumentContent(asset)) {
                    Files.copy(content, contentFile(info), StandardCopyOption.REPLACE_EXISTING);
                }
                documents.write(info, asset);
                exported.add(path);
                tally.written();
            } catch (Exception e) {
                tally.failed("asset " + asset.get(PATH), e);
            }
        }

        boolean removeAll = removeOvertaken && !tally.hasFailures();
        for (Path info : directory.files(INFO_SUFFIX)) {
            if (!directory.isClaimed(info) && (removeAll || isSecondFile(info, exported))) {
                Files.delete(info);
                Files.deleteIfExists(contentFile(info));
                directory.deleteEmptyParents(info);
                tally.deleted(info);
            }
        }
        return tally.toExportResult();
    }

    private boolean isSecondFile(Path info, Set<String> exported) {
        try {
            return exported.contains(pathOf(documents.read(info)));
        } catch (Exception e) {
            log.warn("File is not readable, it is kept: {}", info, e);
            return false;
        }
    }

    @Override
    public ImportResult importData(
            Path dataPath, WorldId worldId, ExternalResourceDTO definition, boolean force, boolean removeOvertaken)
            throws IOException {
        SyncTally tally = new SyncTally();
        List<Path> infos = new SyncDirectory(dataPath.resolve(DIRECTORY)).files(INFO_SUFFIX);
        if (infos.isEmpty()) {
            log.info("No files for asset found");
            return tally.toImportResult();
        }

        String targetWorldId = SyncDocuments.targetWorldId(worldId, definition);
        Set<String> paths = new HashSet<>();
        Set<Object> present = new HashSet<>();

        for (Path info : infos) {
            try {
                Document fileDoc = documents.read(info);
                if (!paths.add(pathOf(fileDoc))) {
                    throw new IOException("There is another file for the same asset");
                }
                Path content = contentFile(info);
                if (!Files.isRegularFile(content, LinkOption.NOFOLLOW_LINKS)) {
                    throw new IOException("File with the content is missing");
                }

                Document asset = documents.toImport(fileDoc, definition, targetWorldId);
                Optional<Document> stored = assetService.findStoredDocument(asset);
                if (!force && stored.isPresent() && SyncDocuments.isNewer(stored.get(), asset)) {
                    log.debug("Skipping asset {} (DB is newer)", info);
                    present.add(stored.get().get(ID));
                    continue;
                }
                present.add(assetService
                        .importDocument(asset, new FileSystemResource(content))
                        .get(ID));
                tally.written();
            } catch (Exception e) {
                tally.failed(dataPath.relativize(info), e);
            }
        }

        if (removeOvertaken && !tally.hasFailures()) {
            for (Document asset : assetService.exportDocuments(targetWorldId)) {
                if (!present.contains(asset.get(ID))) {
                    assetService.deleteDocumentById(asset.get(ID));
                    tally.deleted("asset " + asset.get(PATH));
                }
            }
        }
        return tally.toImportResult();
    }

    private static String pathOf(Document asset) {
        if (asset.get(PATH) instanceof String path && !path.isBlank() && !path.endsWith(INFO_SUFFIX)) {
            return path;
        }
        throw new IllegalArgumentException("Asset without usable path");
    }

    /** The file with the content next to the one with the metadata. */
    private static Path contentFile(Path info) {
        String fileName = info.getFileName().toString();
        return info.resolveSibling(fileName.substring(0, fileName.length() - INFO_SUFFIX.length()));
    }
}
