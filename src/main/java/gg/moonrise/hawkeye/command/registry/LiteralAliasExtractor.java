package gg.moonrise.hawkeye.command.registry;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.incendo.cloud.annotations.ArgumentMode;
import org.incendo.cloud.annotations.SyntaxFragment;
import org.incendo.cloud.annotations.descriptor.CommandDescriptor;
import org.incendo.cloud.annotations.descriptor.ImmutableCommandDescriptor;
import org.incendo.cloud.annotations.extractor.CommandExtractor;
import org.jetbrains.annotations.NotNull;

/**
 * Turns every alias of a literal below the root into a command of its own. Cloud 2.0.1 maps a
 * subcommand to Brigadier as {@code literal(name)} and drops its aliases (only the root's aliases are
 * registered, by Paper), so {@code hawkeye restore|rs} would answer {@code /hawkeye rs} in Cloud but
 * never reach it from a player: Brigadier rejects the input first. Splitting it into
 * {@code hawkeye restore} and {@code hawkeye rs} gives Brigadier a literal node for each name. The
 * copies share the method, so they share its permission and handler.
 */
@RequiredArgsConstructor
public final class LiteralAliasExtractor implements CommandExtractor {

    private final @NotNull CommandExtractor delegate;

    @Override
    public @NotNull Collection<CommandDescriptor> extractCommands(@NotNull Object instance) {
        List<CommandDescriptor> commands = new ArrayList<>();
        for (CommandDescriptor command : delegate.extractCommands(instance)) {
            for (List<SyntaxFragment> syntax : expand(command.syntax())) {
                commands.add(ImmutableCommandDescriptor.copyOf(command).withSyntax(syntax));
            }
        }
        return commands;
    }

    /** Every syntax the aliases spell, the root fragment kept as it is (Paper registers its aliases). */
    private static @NotNull List<List<SyntaxFragment>> expand(@NotNull List<SyntaxFragment> syntax) {
        List<List<SyntaxFragment>> variants = new ArrayList<>();
        variants.add(List.of(syntax.getFirst()));
        for (SyntaxFragment fragment : syntax.subList(1, syntax.size())) {
            List<SyntaxFragment> names = names(fragment);
            List<List<SyntaxFragment>> next = new ArrayList<>(variants.size() * names.size());
            for (List<SyntaxFragment> prefix : variants) {
                for (SyntaxFragment name : names) {
                    List<SyntaxFragment> variant = new ArrayList<>(prefix);
                    variant.add(name);
                    next.add(variant);
                }
            }
            variants = next;
        }
        return variants;
    }

    private static @NotNull List<SyntaxFragment> names(@NotNull SyntaxFragment fragment) {
        if (fragment.argumentMode() != ArgumentMode.LITERAL || fragment.minor().isEmpty()) {
            return List.of(fragment);
        }
        List<SyntaxFragment> names = new ArrayList<>();
        names.add(new SyntaxFragment(fragment.major(), List.of(), ArgumentMode.LITERAL));
        for (String alias : fragment.minor()) {
            names.add(new SyntaxFragment(alias, List.of(), ArgumentMode.LITERAL));
        }
        return names;
    }
}
