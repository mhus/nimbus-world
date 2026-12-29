package de.mhus.nimbus.world.shared.document;

import java.util.regex.Pattern;

/**
 * Runs a caller-supplied regex under a wall-clock budget, so a pattern with
 * catastrophic backtracking cannot block a request thread. A backtracking
 * matcher re-reads characters constantly, therefore checking a deadline in
 * {@code charAt} is enough to abort it.
 */
final class RegexGuard {

    /** Deadline check interval (reads); keeps nanoTime overhead negligible. */
    private static final int CHECK_MASK = 0x3FF;

    private RegexGuard() {}

    /**
     * Like {@code pattern.matcher(line).find()}, but aborts once the deadline
     * ({@link System#nanoTime()} scale) has passed.
     *
     * @throws IllegalArgumentException if the pattern is too expensive
     */
    static boolean find(Pattern pattern, String line, long deadlineNanos) {
        try {
            return pattern.matcher(new DeadlineCharSequence(line, deadlineNanos))
                    .find();
        } catch (StackOverflowError e) {
            throw new IllegalArgumentException("Regex too complex, simplify the pattern", e);
        }
    }

    private static final class DeadlineCharSequence implements CharSequence {
        private final CharSequence delegate;
        private final long deadlineNanos;
        private int reads;

        DeadlineCharSequence(CharSequence delegate, long deadlineNanos) {
            this.delegate = delegate;
            this.deadlineNanos = deadlineNanos;
        }

        @Override
        public char charAt(int index) {
            reads++;
            if ((reads & CHECK_MASK) == 0 && System.nanoTime() - deadlineNanos > 0) {
                throw new IllegalArgumentException(
                        "Search took too long, simplify the pattern (avoid nested quantifiers) or narrow the path");
            }
            return delegate.charAt(index);
        }

        @Override
        public int length() {
            return delegate.length();
        }

        @Override
        public CharSequence subSequence(int start, int end) {
            return new DeadlineCharSequence(delegate.subSequence(start, end), deadlineNanos);
        }

        @Override
        public String toString() {
            return delegate.toString();
        }
    }
}
