package de.mhus.nimbus.world.control.service.sync.impl;

import de.mhus.nimbus.world.control.service.sync.DocumentSyncType;
import de.mhus.nimbus.world.control.service.sync.SyncDocuments;
import de.mhus.nimbus.world.shared.world.WBackdropService;
import org.springframework.stereotype.Service;

/** Import/export of backdrops, unique by backdropId. */
@Service
public class BackdropResourceSyncType extends DocumentSyncType {

    public BackdropResourceSyncType(WBackdropService backdropService, SyncDocuments documents) {
        super("backdrop", "backdrops", "backdropId", backdropService, documents);
    }
}
