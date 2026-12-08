package gg.moonrise.hawkeye.command.registry;

import static org.junit.jupiter.api.Assertions.assertEquals;

import gg.moonrise.hawkeye.config.file.CommandsConfig;
import gg.moonrise.hawkeye.support.TestCommandManager;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.incendo.cloud.annotations.AnnotationParser;
import org.incendo.cloud.annotations.Argument;
import org.incendo.cloud.annotations.Command;
import org.incendo.cloud.annotations.SyntaxFragment;
import org.incendo.cloud.annotations.descriptor.CommandDescriptor;
import org.incendo.cloud.internal.CommandNode;
import org.junit.jupiter.api.Test;

public class LiteralAliasExtractorTest {

    @Test
    public void eachSubcommandAliasBecomesItsOwnCommand() {
        TestCommandManager manager = new TestCommandManager();
        AnnotationParser<CommandSourceStack> parser = parser(manager);

        List<String> syntaxes = parser.commandExtractor().extractCommands(new Sample()).stream()
                .map(LiteralAliasExtractorTest::syntax)
                .sorted()
                .toList();
        assertEquals(List.of(
                "hawkeye|he i",
                "hawkeye|he inspect",
                "hawkeye|he near radius",
                "hawkeye|he restore parameters",
                "hawkeye|he rs parameters"), syntaxes);
    }

    @Test
    public void noLiteralBelowTheRootKeepsAnAlias() {
        TestCommandManager manager = new TestCommandManager();
        parser(manager).parse(new Sample());

        CommandNode<CommandSourceStack> root = manager.commandTree().getNamedNode("hawkeye");
        assertEquals(Set.of("hawkeye", "he"), Set.copyOf(root.component().aliases()));
        Set<String> subcommands = new TreeSet<>();
        for (CommandNode<CommandSourceStack> child : root.children()) {
            String name = child.component().name();
            subcommands.add(name);
            assertEquals(List.of(), child.component().alternativeAliases().stream()
                    .filter(alias -> !alias.equals(name)).toList(), name);
        }
        assertEquals(Set.of("i", "inspect", "near", "restore", "rs"), subcommands);
    }

    private static AnnotationParser<CommandSourceStack> parser(TestCommandManager manager) {
        AnnotationParser<CommandSourceStack> parser = new AnnotationParser<>(manager, CommandSourceStack.class);
        parser.stringProcessor(CommandAliasProcessor.of(new CommandsConfig(), Set.of("inspect", "restore", "near")));
        parser.commandExtractor(new LiteralAliasExtractor(parser.commandExtractor()));
        return parser;
    }

    private static String syntax(CommandDescriptor command) {
        StringBuilder text = new StringBuilder();
        for (SyntaxFragment fragment : command.syntax()) {
            if (!text.isEmpty()) {
                text.append(' ');
            }
            text.append(fragment.major());
            fragment.minor().forEach(alias -> text.append('|').append(alias));
        }
        return text.toString();
    }

    /** Commands shaped like Hawkeye's: a root, aliased and plain subcommands, and arguments. */
    public static final class Sample {

        @Command("hawkeye inspect")
        public void inspect() {
        }

        @Command("hawkeye restore [parameters]")
        public void restore(@Argument("parameters") String parameters) {
        }

        @Command("hawkeye near [radius]")
        public void near(@Argument("radius") Integer radius) {
        }
    }
}
