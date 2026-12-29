package gg.moonrise.hawkeye.util.text;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import org.jetbrains.annotations.NotNull;

/** Tab-completion helpers for {@code @Suggestions} providers. */
public final class Completions {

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
     * Where the part of a parameter list that is being completed begins: its last word, or the last value of it
     * ({@code i:stone,dia} completes {@code dia}).
     *
     * @param input the parameter list typed so far
     * @return the index, the length of {@code input} when nothing of the part is typed yet
     */
    public static int start(@NotNull String input) {
        int word = input.lastIndexOf(' ') + 1;
        int colon = input.indexOf(':', word);
        return colon < 0 ? word : Math.max(colon, input.lastIndexOf(',')) + 1;
    }

    /**
     * Whether a suggestion completes an argument: it contains what was typed, or it is the argument with its last part
     * ({@link #start}) replaced by something that contains that part. Case is ignored.
     *
     * @param suggestion the suggestion, which replaces the whole argument
     * @param input      the argument typed so far
     * @return {@code true} to offer it
     */
    public static boolean completes(@NotNull String suggestion, @NotNull String input) {
        String offered = suggestion.toLowerCase(Locale.ROOT);
        String typed = input.toLowerCase(Locale.ROOT);
        int start = start(typed);
        return offered.contains(typed)
                || offered.startsWith(typed.substring(0, start)) && offered.indexOf(typed.substring(start), start) >= 0;
    }
}
