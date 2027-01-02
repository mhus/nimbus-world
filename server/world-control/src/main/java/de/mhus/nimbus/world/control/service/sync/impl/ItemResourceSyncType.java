package de.mhus.nimbus.world.control.service.sync.impl;

import de.mhus.nimbus.world.control.service.sync.DocumentSyncType;
import de.mhus.nimbus.world.control.service.sync.SyncDocuments;
import de.mhus.nimbus.world.shared.world.WItemService;
import org.springframework.stereotype.Service;

/** Import/export of item templates, unique by name. */
@Service
public class ItemResourceSyncType extends DocumentSyncType {

    public ItemResourceSyncType(WItemService itemService, SyncDocuments documents) {
        super("item", "items", "name", itemService, documents);
    }
}
