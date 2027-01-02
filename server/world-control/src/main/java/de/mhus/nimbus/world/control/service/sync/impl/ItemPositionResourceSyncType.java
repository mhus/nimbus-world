package de.mhus.nimbus.world.control.service.sync.impl;

import de.mhus.nimbus.world.control.service.sync.DocumentSyncType;
import de.mhus.nimbus.world.control.service.sync.DocumentTransformer;
import de.mhus.nimbus.world.control.service.sync.EpochNames;
import de.mhus.nimbus.world.control.service.sync.SyncDocuments;
import de.mhus.nimbus.world.shared.world.WItemPositionService;
import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import org.bson.Document;
import org.springframework.stereotype.Service;

/** Import/export of placed items, unique by place in each epoch. */
@Service
public class ItemPositionResourceSyncType extends DocumentSyncType {

    public ItemPositionResourceSyncType(WItemPositionService itemPositionService, SyncDocuments documents) {
        super("itemposition", "itempositions", "itemId", itemPositionService, documents);
    }

    @Override
    protected List<String> fileNames(Document doc) {
        return List.of(EpochNames.fileName(place(doc), doc));
    }

    @Override
    protected Set<String> identities(Document doc) {
        return EpochNames.identities(place(doc), doc);
    }

    @Override
    protected void upgrade(Document doc) {
        DocumentTransformer.ensureEpoches(doc);
    }

    private static String place(Document doc) {
        Document position = doc.getEmbedded(List.of("publicData", "position"), Document.class);
        if (position == null) {
            throw new IllegalArgumentException("Item without position");
        }
        return coordinate(position, "x") + "_" + coordinate(position, "y") + "_" + coordinate(position, "z");
    }

    private static String coordinate(Document position, String axis) {
        if (position.get(axis) instanceof Number number) {
            return new BigDecimal(number.toString()).stripTrailingZeros().toPlainString();
        }
        throw new IllegalArgumentException("Item without position." + axis);
    }
}
