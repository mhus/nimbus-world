package de.mhus.nimbus.world.control.service.sync.impl;

import de.mhus.nimbus.world.control.service.sync.DocumentSyncType;
import de.mhus.nimbus.world.control.service.sync.DocumentTransformer;
import de.mhus.nimbus.world.control.service.sync.EpochNames;
import de.mhus.nimbus.world.control.service.sync.SyncDocuments;
import de.mhus.nimbus.world.shared.world.WHexGridService;
import java.util.List;
import java.util.Set;
import org.bson.Document;
import org.springframework.stereotype.Service;

/** Import/export of hex grids, unique by position in each epoch. */
@Service
public class HexGridResourceSyncType extends DocumentSyncType {

    public HexGridResourceSyncType(WHexGridService hexGridService, SyncDocuments documents) {
        super("hexgrid", "hexgrids", "position", hexGridService, documents);
    }

    @Override
    protected List<String> fileNames(Document doc) {
        return List.of(EpochNames.fileName(requireText(doc, "position"), doc));
    }

    @Override
    protected Set<String> identities(Document doc) {
        return EpochNames.identities(requireText(doc, "position"), doc);
    }

    @Override
    protected void upgrade(Document doc) {
        DocumentTransformer.ensureEpoches(doc);
    }
}
