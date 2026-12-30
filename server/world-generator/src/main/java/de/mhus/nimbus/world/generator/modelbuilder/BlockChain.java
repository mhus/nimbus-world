package de.mhus.nimbus.world.generator.modelbuilder;

import de.mhus.nimbus.generated.types.Vector3Int;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/** Divides a curve into pieces, one for each block position it passes. */
final class BlockChain {

    /** Shorter pieces are added to the next one. */
    private static final double MIN_LENGTH = 0.35;

    private BlockChain() {}

    /** Part of the curve between two of its points that is drawn by the block at the position. */
    record Piece(Vector3Int position, int from, int to) {}

    /**
     * The pieces follow each other without gaps. Where a position is not free the next piece starts earlier, so
     * a branch reaches into the trunk it starts at.
     *
     * @param points close to each other
     */
    static List<Piece> divide(List<Vec3> points, Predicate<Vector3Int> isFree) {
        List<Piece> pieces = new ArrayList<>();
        Set<Vector3Int> used = new HashSet<>();
        int start = 0;
        int index = 0;
        int last = points.size() - 1;
        while (index < last) {
            Vector3Int position = positionOf(points, index);
            int end = index + 1;
            while (end < last && positionOf(points, end).equals(position)) {
                end++;
            }
            boolean longEnough = points.get(end).minus(points.get(index)).length() >= MIN_LENGTH;
            if (longEnough && isFree.test(position) && used.add(position)) {
                pieces.add(new Piece(position, start, end));
                start = end;
            }
            index = end;
        }
        if (!pieces.isEmpty() && start < last) {
            Piece piece = pieces.removeLast();
            pieces.add(new Piece(piece.position(), piece.from(), last));
        }
        return pieces;
    }

    private static Vector3Int positionOf(List<Vec3> points, int index) {
        return points.get(index).middle(points.get(index + 1)).toPosition();
    }
}
