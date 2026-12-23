package gg.moonrise.hawkeye.core.service.importer.mapping.item;

import java.io.IOException;
import java.io.InputStream;
import java.io.ObjectStreamClass;
import org.bukkit.util.io.BukkitObjectInputStream;
import org.jetbrains.annotations.NotNull;

/** Reads a stream that may hold constants of an enum the server's API no longer has ({@link FormerAttribute}). */
@SuppressWarnings("deprecation")
final class ItemMetaStream extends BukkitObjectInputStream {

    private static final String ATTRIBUTE = "org.bukkit.attribute.Attribute";

    /**
     * A stream.
     *
     * @param in the bytes a {@code BukkitObjectOutputStream} wrote
     * @throws IOException when they do not start as such a stream does
     */
    ItemMetaStream(@NotNull InputStream in) throws IOException {
        super(in);
    }

    @Override
    protected @NotNull ObjectStreamClass readClassDescriptor() throws IOException, ClassNotFoundException {
        ObjectStreamClass read = super.readClassDescriptor();
        return ATTRIBUTE.equals(read.getName()) ? ObjectStreamClass.lookup(FormerAttribute.class) : read;
    }

    @Override
    protected @NotNull Class<?> resolveClass(@NotNull ObjectStreamClass type)
            throws IOException, ClassNotFoundException {
        return FormerAttribute.class.getName().equals(type.getName()) ? FormerAttribute.class
                : super.resolveClass(type);
    }
}
