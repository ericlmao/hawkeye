package gg.moonrise.hawkeye.util.text;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import org.jetbrains.annotations.NotNull;

/** Tab-completion helpers for {@code @Suggestions} providers. */
public final class Completions {

    /** What separates the parts of a value: those of a list or a box, and a radius from its centre. */
    private static final String PART_ENDS = ",@";

    private Completions() {
    }

    /**
     * The candidates that contain {@code input}, ignoring case, so partial input anywhere in a name
     * matches (never {@code startsWith}).
     *
     * @param candidates every possible suggestion
     * @param input      what the sender typed so far
     * @return the matching candidates in their original order
     */
    public static @NotNull List<String> containing(@NotNull Collection<String> candidates, @NotNull String input) {
        String needle = input.toLowerCase(Locale.ROOT);
        return candidates.stream()
                .filter(candidate -> candidate.toLowerCase(Locale.ROOT).contains(needle))
                .toList();
    }

    /**
     * {@link #containing(Collection, String)} for a long list: those that begin with {@code input} come first, so the
     * limit never costs what is most likely meant ({@code stone} among the names that contain it).
     *
     * @param candidates every possible suggestion
     * @param input      what the sender typed so far
     * @param limit      how many to return at most
     * @return the matching candidates, each group in its original order
     */
    public static @NotNull List<String> containing(@NotNull Collection<String> candidates, @NotNull String input,
            int limit) {
        String needle = input.toLowerCase(Locale.ROOT);
        List<String> found = new ArrayList<>();
        List<String> within = new ArrayList<>();
        for (String candidate : candidates) {
            if (found.size() == limit) {
                break;
            }
            int at = candidate.toLowerCase(Locale.ROOT).indexOf(needle);
            if (at == 0) {
                found.add(candidate);
            } else if (at > 0 && within.size() < limit) {
                within.add(candidate);
            }
        }
        found.addAll(within.subList(0, Math.min(within.size(), limit - found.size())));
        return List.copyOf(found);
    }

    /**
     * Whether a suggestion completes an argument: it contains what was typed, or it is the argument with its last part
     * replaced by something that contains that part. The part is the last word, or in {@code prefix:value} the value or
     * what follows a comma or an {@code @} in it: which of them, only the provider knows ({@code i:stone,dia} completes
     * {@code dia}, {@code at:12,6} the whole {@code 12,6}). Case is ignored.
     *
     * @param suggestion the suggestion, which replaces the whole argument
     * @param input      the argument typed so far
     * @return {@code true} to offer it
     */
    public static boolean completes(@NotNull String suggestion, @NotNull String input) {
        String offered = suggestion.toLowerCase(Locale.ROOT);
        String typed = input.toLowerCase(Locale.ROOT);
        if (offered.contains(typed)) {
            return true;
        }
        int word = typed.lastIndexOf(' ') + 1;
        int first = Math.max(word, typed.indexOf(':', word) + 1);
        int start = 0;
        while (start < typed.length() && start < offered.length() && typed.charAt(start) == offered.charAt(start)) {
            start++;
        }
        if (start < first) {
            return false;
        }
        // The last part whose beginning both share is enough: a suggestion that contains an earlier part after that
        // part's beginning contains this one after its own.
        while (start > first && PART_ENDS.indexOf(typed.charAt(start - 1)) < 0) {
            start--;
        }
        return offered.indexOf(typed.substring(start), start) >= 0;
    }
}
