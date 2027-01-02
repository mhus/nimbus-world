package de.mhus.nimbus.world.control.service.sync;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.bson.Document;

/** File names and identities of documents which exist once per place and epoch. */
public final class EpochNames {

    private static final List<Integer> BASE = List.of(0);

    private EpochNames() {}

    /** The place, followed by the epochs unless it is only the base epoch. */
    public static String fileName(String place, Document doc) {
        List<Integer> epochs = epochsOf(doc);
        return epochs.equals(BASE)
                ? place
                : place + "@" + epochs.stream().map(String::valueOf).collect(Collectors.joining("-"));
    }

    /** The place in each of its epochs. */
    public static Set<String> identities(String place, Document doc) {
        return epochsOf(doc).stream().map(epoch -> place + "@" + epoch).collect(Collectors.toSet());
    }

    private static List<Integer> epochsOf(Document doc) {
        List<Integer> epochs = doc.getList("epoches", Number.class, List.of()).stream()
                .map(Number::intValue)
                .distinct()
                .sorted()
                .toList();
        return epochs.isEmpty() ? BASE : epochs;
    }
}
