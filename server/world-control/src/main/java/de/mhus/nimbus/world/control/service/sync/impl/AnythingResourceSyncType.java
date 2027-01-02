package de.mhus.nimbus.world.control.service.sync.impl;

import de.mhus.nimbus.world.control.service.sync.DocumentSyncType;
import de.mhus.nimbus.world.control.service.sync.SyncDocuments;
import de.mhus.nimbus.world.shared.world.WAnythingService;
import java.util.List;
import org.bson.Document;
import org.springframework.stereotype.Service;

/** Import/export of generic entities, unique by collection and name. */
@Service
public class AnythingResourceSyncType extends DocumentSyncType {

    public AnythingResourceSyncType(WAnythingService anythingService, SyncDocuments documents) {
        super("anything", "anything", "name", anythingService, documents);
    }

    @Override
    protected List<String> fileNames(Document doc) {
        return List.of(requireText(doc, "collection"), requireText(doc, "name"));
    }
}
