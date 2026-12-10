package gg.moonrise.hawkeye.support;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import org.jetbrains.annotations.NotNull;

/**
 * The plugin's own classes (the main and newerApi source sets, what the jar ships) for ArchUnit, imported
 * once per test JVM from the class directories the build passes in {@value #PROPERTY}. Importing those
 * directories finds exactly the classes {@code importPackages("gg.moonrise.hawkeye")} with
 * {@code DO_NOT_INCLUDE_TESTS} found, without listing every jar on the test class path; and
 * {@code archunit.properties} turns off resolving the classes they use from the class path (Paper, Spring, the
 * JDK), which no rule looks at: the layer rules consider dependencies inside the layers only.
 */
public final class PluginClasses {

    /** The system property holding the class directories, separated by {@link File#pathSeparator}. */
    public static final String PROPERTY = "hawkeye.plugin.classes";

    private PluginClasses() {
    }

    /**
     * The imported classes.
     *
     * @return every class of main and newerApi
     */
    public static @NotNull JavaClasses imported() {
        return Imported.CLASSES;
    }

    /**
     * The class directories the build passed.
     *
     * @return the existing directories
     */
    public static @NotNull List<Path> directories() {
        String dirs = System.getProperty(PROPERTY);
        if (dirs == null || dirs.isBlank()) {
            throw new IllegalStateException("the build passes " + PROPERTY);
        }
        return Arrays.stream(dirs.split(File.pathSeparator)).map(Path::of).filter(Files::isDirectory).toList();
    }

    /** Imports on first use (holder idiom), so a JVM that runs no ArchUnit test pays nothing. */
    private static final class Imported {

        private static final JavaClasses CLASSES = new ClassFileImporter().importPaths(directories());
    }
}
