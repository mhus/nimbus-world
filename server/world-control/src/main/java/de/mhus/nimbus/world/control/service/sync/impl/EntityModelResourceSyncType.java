package de.mhus.nimbus.world.control.service.sync.impl;

import de.mhus.nimbus.world.control.service.sync.DocumentSyncType;
import de.mhus.nimbus.world.control.service.sync.SyncDocuments;
import de.mhus.nimbus.world.shared.world.WEntityModelService;
import org.springframework.stereotype.Service;

/** Import/export of entity models, unique by name. */
@Service
public class EntityModelResourceSyncType extends DocumentSyncType {

    public EntityModelResourceSyncType(WEntityModelService entityModelService, SyncDocuments documents) {
        super("entitymodel", "entitymodels", "name", entityModelService, documents);
    }
}
