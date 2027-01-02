package de.mhus.nimbus.world.control.service.sync.impl;

import de.mhus.nimbus.world.control.service.sync.DocumentSyncType;
import de.mhus.nimbus.world.control.service.sync.DocumentTransformer;
import de.mhus.nimbus.world.control.service.sync.SyncDocuments;
import de.mhus.nimbus.world.shared.world.WEntityService;
import org.bson.Document;
import org.springframework.stereotype.Service;

/** Import/export of entities, unique by name. */
@Service
public class EntityResourceSyncType extends DocumentSyncType {

    public EntityResourceSyncType(WEntityService entityService, SyncDocuments documents) {
        super("entity", "entities", "name", entityService, documents);
    }

    @Override
    protected void upgrade(Document doc) {
        doc.putIfAbsent("name", doc.get("entityId"));
        DocumentTransformer.ensureEpoches(doc);
    }
}
