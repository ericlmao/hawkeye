package gg.moonrise.hawkeye.support;

import gg.moonrise.moss.spring.Disableable;
import org.jetbrains.annotations.NotNull;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

/** A plugin whose first bean to stop does what a test asks for, while every other bean is still at work. */
public class StoppingHawkeyePlugin extends TestHawkeyePlugin {

    private Disableable first = () -> { };

    /**
     * Sets what happens while the first bean stops.
     *
     * @param work the work, on the thread that disables the plugin
     */
    public void whileStopping(@NotNull Disableable work) {
        first = work;
    }

    @Override
    public void loadInitialComponents(@NotNull AnnotationConfigApplicationContext context) {
        super.loadInitialComponents(context);
        // Beans stop in the order they were registered, and the scan comes after this.
        context.registerBean("stopsFirst", Disableable.class, () -> () -> first.onDisable());
    }
}
