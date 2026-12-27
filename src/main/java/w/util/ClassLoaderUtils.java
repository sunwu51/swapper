package w.util;

public final class ClassLoaderUtils {
    private ClassLoaderUtils() {}

    /** Marker for Swapper-owned loaders whose lifetime must not be extended by global caches. */
    public interface Temporary {}

    public static boolean isTemporaryClassLoader(ClassLoader loader) {
        // Groovy defines scripts and closures in InnerLoader, below our WGroovyClassLoader.
        // Do not match Groovy classes by name: the application may use its own Groovy runtime.
        for (ClassLoader current = loader; current != null; current = current.getParent()) {
            if (current instanceof Temporary) return true;
        }
        return false;
    }
}
