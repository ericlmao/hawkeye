package gg.moonrise.hawkeye.support;

import gg.moonrise.hawkeye.HawkeyePlugin;
import gg.moonrise.moss.spring.Loadable;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import org.jetbrains.annotations.NotNull;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.util.ClassUtils;

/**
 * {@link HawkeyePlugin} for MockBukkit. MockBukkit 4.119 loads plugins through a ByteBuddy subclass
 * named {@code <SimpleName>Proxy} in the unnamed package, and Moss scans
 * {@code getClass().getPackageName()} for beans, which would then be the whole class path. This
 * subclass does exactly what {@code MossPaper.onLoad} does, with the real base package; the error log,
 * enabling, listener registration and disabling stay {@link HawkeyePlugin}'s, Moss's and plugin-engine's own
 * code.
 *
 * <p>The first plugin a test JVM loads scans the base package as Moss does; every later one registers the
 * classes that scan found, in the same order. The scan walks every class file under the package (main, newerApi
 * and test classes) and was most of a plugin load; registering the same classes gives the same bean definitions,
 * names and {@code @ConditionalOnApi} results (the conditions only ask the class loader, which never changes).
 */
public class TestHawkeyePlugin extends HawkeyePlugin {

    /** The package {@code MossPaper} scans in production. */
    public static final String BASE_PACKAGE = HawkeyePlugin.class.getPackageName();

    /** The component classes the first scan found, in scan order; written once per JVM. */
    private static volatile List<Class<?>> scanned;

    @Override
    protected void startContext() {
        AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
        CONTEXT = context;
        context.setClassLoader(TestHawkeyePlugin.class.getClassLoader());
        loadInitialComponents(context);
        registerComponents(context);
        context.refresh();
        context.start();
        invokeBeans(Loadable.class, loadable -> loadable.onLoad(context), (loadable, e) -> {
            throw new IllegalStateException("Failed to load " + loadable.getClass().getSimpleName(), e);
        });
    }

    private static void registerComponents(@NotNull AnnotationConfigApplicationContext context) {
        List<Class<?>> components = scanned;
        if (components != null) {
            context.register(components.toArray(Class<?>[]::new));
            return;
        }
        Set<String> before = Set.of(context.getBeanDefinitionNames());
        context.scan(BASE_PACKAGE);
        scanned = Arrays.stream(context.getBeanDefinitionNames())
                .filter(name -> !before.contains(name))
                .<Class<?>>map(name -> ClassUtils.resolveClassName(
                        context.getBeanDefinition(name).getBeanClassName(), context.getClassLoader()))
                .toList();
    }
}
