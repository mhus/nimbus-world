package de.mhus.nimbus.world.control.service.sync.impl;

import de.mhus.nimbus.world.control.service.sync.DocumentSyncType;
import de.mhus.nimbus.world.control.service.sync.SyncDocuments;
import de.mhus.nimbus.world.shared.world.WDocumentService;
import java.util.List;
import java.util.Set;
import org.apache.commons.lang3.StringUtils;
import org.bson.Document;
import org.springframework.stereotype.Service;

/** Import/export of documents, unique by documentId and sorted into directories by collection. */
@Service
public class DocumentResourceSyncType extends DocumentSyncType {

    public DocumentResourceSyncType(WDocumentService documentService, SyncDocuments documents) {
        super("document", "documents", "documentId", documentService, documents);
    }

    @Override
    protected List<String> fileNames(Document doc) {
        return List.of(
                StringUtils.defaultIfBlank(doc.getString("collection"), "_default"), requireText(doc, "documentId"));
    }

    @Override
    protected Set<String> identities(Document doc) {
        return Set.of(requireText(doc, "documentId"));
    }

    /** Read-only documents come from the resources of the server and not from files. */
    @Override
    protected boolean isKept(Document doc) {
        return Boolean.TRUE.equals(doc.getBoolean("readOnly"));
    }
}
