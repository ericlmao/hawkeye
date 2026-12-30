package gg.moonrise.hawkeye.support.reports;

import java.lang.reflect.Method;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.InvocationInterceptor;
import org.junit.jupiter.api.extension.ReflectiveInvocationContext;

/**
 * Lets JUnit go through every test and every row of a parameterized one without running any of their code.
 * It must never reach a real run, where every test would pass unseen: it has a source set of its own, which no task
 * that runs tests has on its class path, and it runs the code as usual unless {@link TestReports} set
 * {@link #PARAMETER} for its own request.
 */
public final class SkipBodies implements InvocationInterceptor {

    /** The JUnit configuration parameter that has to be {@code true} for the code to be skipped. */
    static final String PARAMETER = "hawkeye.test-inventory";

    @Override
    public void interceptBeforeAllMethod(@NotNull Invocation<Void> invocation,
            @NotNull ReflectiveInvocationContext<Method> method, @NotNull ExtensionContext context) throws Throwable {
        skip(invocation, context);
    }

    @Override
    public void interceptBeforeEachMethod(@NotNull Invocation<Void> invocation,
            @NotNull ReflectiveInvocationContext<Method> method, @NotNull ExtensionContext context) throws Throwable {
        skip(invocation, context);
    }

    @Override
    public void interceptTestMethod(@NotNull Invocation<Void> invocation,
            @NotNull ReflectiveInvocationContext<Method> method, @NotNull ExtensionContext context) throws Throwable {
        skip(invocation, context);
    }

    @Override
    public void interceptTestTemplateMethod(@NotNull Invocation<Void> invocation,
            @NotNull ReflectiveInvocationContext<Method> method, @NotNull ExtensionContext context) throws Throwable {
        skip(invocation, context);
    }

    /** The tests of a factory are only known once its code ran, so they cannot be listed: that fails the check. */
    @Override
    public <T> T interceptTestFactoryMethod(@NotNull Invocation<T> invocation,
            @NotNull ReflectiveInvocationContext<Method> method, @NotNull ExtensionContext context) throws Throwable {
        if (asked(context)) {
            throw new UnsupportedOperationException("a @TestFactory cannot be listed, use a @ParameterizedTest");
        }
        return invocation.proceed();
    }

    @Override
    public void interceptAfterEachMethod(@NotNull Invocation<Void> invocation,
            @NotNull ReflectiveInvocationContext<Method> method, @NotNull ExtensionContext context) throws Throwable {
        skip(invocation, context);
    }

    @Override
    public void interceptAfterAllMethod(@NotNull Invocation<Void> invocation,
            @NotNull ReflectiveInvocationContext<Method> method, @NotNull ExtensionContext context) throws Throwable {
        skip(invocation, context);
    }

    private static void skip(@NotNull Invocation<Void> invocation, @NotNull ExtensionContext context)
            throws Throwable {
        if (asked(context)) {
            invocation.skip();
        } else {
            invocation.proceed();
        }
    }

    private static boolean asked(@NotNull ExtensionContext context) {
        return context.getConfigurationParameter(PARAMETER).filter("true"::equals).isPresent();
    }
}
