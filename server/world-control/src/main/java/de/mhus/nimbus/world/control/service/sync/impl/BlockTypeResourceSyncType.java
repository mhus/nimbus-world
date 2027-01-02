package de.mhus.nimbus.world.control.service.sync.impl;

import de.mhus.nimbus.world.control.service.sync.DocumentSyncType;
import de.mhus.nimbus.world.control.service.sync.SyncDocuments;
import de.mhus.nimbus.world.shared.world.WBlockTypeService;
import org.bson.Document;
import org.springframework.stereotype.Service;

/** Import/export of block types, unique by name. */
@Service
public class BlockTypeResourceSyncType extends DocumentSyncType {

    public BlockTypeResourceSyncType(WBlockTypeService blockTypeService, SyncDocuments documents) {
        super("blocktype", "blocktypes", "name", blockTypeService, documents);
    }

    @Override
    protected void upgrade(Document doc) {
        doc.putIfAbsent("name", doc.get("blockId"));
        // Unquoted numeric ids in files of earlier releases
        if (doc.get("publicData") instanceof Document publicData && publicData.get("_id") instanceof Number id) {
            publicData.put("_id", id.toString());
        }
    }
}
