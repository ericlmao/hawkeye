package gg.moonrise.hawkeye.support.reports;

import java.io.IOException;
import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.platform.commons.support.AnnotationSupport;
import org.junit.platform.engine.TestExecutionResult;
import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.engine.support.descriptor.MethodSource;
import org.junit.platform.launcher.TestExecutionListener;
import org.junit.platform.launcher.TestIdentifier;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

/**
 * Checks after a whole run that the XML reports hold exactly the test cases of the compiled tests, benchmarks and every
 * row of a parameterized test included, and that each passed (the {@code verifyTestReports} task, run on Jenkins).
 * JUnit itself lists the cases, also those of a disabled test, by going through them with {@link SkipBodies}. So a new
 * test needs no entry anywhere, and a case that a filter, a crash or a missing server left out is named.
 */
public final class TestReports {

    private static final List<Class<? extends Annotation>> SETUP = List.of(BeforeAll.class, BeforeEach.class,
            AfterEach.class, AfterAll.class);

    private final Set<String> expected = new TreeSet<>();
    private final Set<String> reported = new TreeSet<>();
    private final List<String> problems = new ArrayList<>();

    private TestReports() {
    }

    /**
     * Exits with status 1, after naming every problem, unless the reports are complete.
     *
     * @param arguments the folder of the compiled tests, then the folders of the reports
     * @throws Exception when a class or a report cannot be read
     */
    public static void main(@NotNull String @NotNull [] arguments) throws Exception {
        TestReports reports = new TestReports();
        reports.list(Path.of(arguments[0]));
        for (String folder : Arrays.asList(arguments).subList(1, arguments.length)) {
            reports.read(Path.of(folder));
        }
        System.exit(reports.finish() ? 0 : 1);
    }

    /** Every case JUnit finds, and every class and method that looks like a test but is none. */
    private void list(@NotNull Path classes) throws IOException, ClassNotFoundException {
        Set<String> tested = new TreeSet<>();
        Set<MethodSource> tests = new HashSet<>();
        LauncherFactory.create().execute(LauncherDiscoveryRequestBuilder.request()
                .selectors(DiscoverySelectors.selectClasspathRoots(Set.of(classes)))
                .configurationParameter(SkipBodies.PARAMETER, "true")
                .configurationParameter("junit.jupiter.extensions.autodetection.enabled", "true")
                .configurationParameter("junit.jupiter.extensions.autodetection.include", SkipBodies.class.getName())
                .configurationParameter("junit.jupiter.conditions.deactivate", "*")
                .build(), new TestExecutionListener() {
                    @Override
                    public void executionSkipped(@NotNull TestIdentifier test, @NotNull String reason) {
                        problems.add("cannot list " + test.getDisplayName() + ": " + reason);
                    }

                    @Override
                    public void executionFinished(@NotNull TestIdentifier test, @NotNull TestExecutionResult result) {
                        result.getThrowable().ifPresent(cause -> problems.add("cannot list " + test.getDisplayName()
                                + ": " + cause));
                        if (test.getSource().orElse(null) instanceof MethodSource method) {
                            tests.add(method);
                        }
                        if (!test.isTest()) {
                            return;
                        }
                        if (test.getSource().orElse(null) instanceof MethodSource method) {
                            tested.add(method.getClassName());
                            String name = method.getClassName() + ": " + test.getDisplayName();
                            if (!expected.add(name)) {
                                problems.add("two tests of one name: " + name);
                            }
                        } else {
                            problems.add("not a test method: " + test.getDisplayName());
                        }
                    }
                });
        try (Stream<Path> files = Files.walk(classes)) {
            for (Path file : files.filter(path -> path.toString().endsWith(".class")).toList()) {
                String name = classes.relativize(file).toString().replace(file.getFileSystem().getSeparator(), ".")
                        .replaceFirst("\\.class$", "");
                boolean named = name.endsWith("Test") || name.endsWith("Benchmark");
                if (named && !tested.contains(name)) {
                    problems.add("no test in " + name);
                }
                if (tested.contains(name)) {
                    Class<?> type = Class.forName(name, false, getClass().getClassLoader());
                    for (Method method : type.getDeclaredMethods()) {
                        if (looksLikeTest(method) && !tests.contains(MethodSource.from(type, method))
                                && SETUP.stream().noneMatch(setup -> AnnotationSupport.isAnnotated(method, setup))) {
                            problems.add("neither a test nor its setup: " + name + "." + method.getName());
                        }
                    }
                }
            }
        }
        if (expected.isEmpty()) {
            problems.add("no tests in " + classes);
        }
    }

    /** Whether a method is public, as tests are, or has an annotation of JUnit, as only tests and their setup have. */
    private static boolean looksLikeTest(@NotNull Method method) {
        return !method.isSynthetic() && (Modifier.isPublic(method.getModifiers())
                && !Modifier.isStatic(method.getModifiers()) || Arrays.stream(method.getAnnotations())
                .anyMatch(annotation -> annotation.annotationType().getName().startsWith("org.junit.")));
    }

    private void read(@NotNull Path folder) throws IOException, ParserConfigurationException, SAXException {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        DocumentBuilder parser = factory.newDocumentBuilder();
        int files = 0;
        if (Files.isDirectory(folder)) {
            try (DirectoryStream<Path> reports = Files.newDirectoryStream(folder, "TEST-*.xml")) {
                for (Path report : reports) {
                    files++;
                    Element suite = parser.parse(report.toFile()).getDocumentElement();
                    NodeList cases = suite.getElementsByTagName("testcase");
                    if (cases.getLength() == 0 || !suite.getAttribute("tests").equals("" + cases.getLength())) {
                        problems.add(report.getFileName() + " announces " + suite.getAttribute("tests")
                                + " cases and holds " + cases.getLength());
                    }
                    for (int i = 0; i < cases.getLength(); i++) {
                        read((Element) cases.item(i));
                    }
                }
            }
        }
        if (files == 0) {
            problems.add("no reports in " + folder);
        }
    }

    private void read(@NotNull Element test) {
        String name = test.getAttribute("classname") + ": " + test.getAttribute("name");
        if (!reported.add(name)) {
            problems.add("reported twice: " + name);
        }
        for (String outcome : List.of("skipped", "failure", "error")) {
            if (test.getElementsByTagName(outcome).getLength() > 0) {
                problems.add(outcome + ": " + name);
            }
        }
    }

    private boolean finish() {
        expected.stream().filter(name -> !reported.contains(name))
                .forEach(name -> problems.add("did not run: " + name));
        reported.stream().filter(name -> !expected.contains(name))
                .forEach(name -> problems.add("not a test of this build: " + name));
        String total = reported.size() + " of " + expected.size() + " cases in " + expected.stream()
                .map(name -> name.substring(0, name.indexOf(':'))).collect(Collectors.toSet()).size() + " classes";
        if (problems.isEmpty()) {
            System.out.println(total + ": all ran and passed, none was skipped");
            return true;
        }
        System.err.println(total + ", " + problems.size() + " problem(s):");
        problems.forEach(problem -> System.err.println("  " + problem));
        return false;
    }
}
