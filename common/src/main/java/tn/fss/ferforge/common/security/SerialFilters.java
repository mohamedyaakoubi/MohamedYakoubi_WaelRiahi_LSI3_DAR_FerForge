package tn.fss.ferforge.common.security;

import java.io.ObjectInputFilter;
import java.util.function.Consumer;

/**
 * The allow-list for every Java deserialization in the project (threat model T1).
 *
 * <p>Java deserialization of untrusted data can run code through "gadget chains". RMI reads
 * serialized objects from the network, so every process installs this filter JVM-wide before any
 * network code ({@link #installJvmFilter}). Oracle's documentation states that setting the
 * {@code jdk.serialFilter} property with {@code System.setProperty} does not set the filter, so the
 * program calls {@code ObjectInputFilter.Config.setSerialFilter} itself; test JVMs get the same
 * pattern on the command line. The filter is also applied directly to streams that the code opens.
 *
 * <p>Limits come first; then the classes that may be read; the final {@code !*} refuses everything
 * else, because a class that matches no pattern is otherwise allowed.
 */
public final class SerialFilters {

    /** Deepest object graph accepted. Our value types are flat; 20 leaves room for RMI internals. */
    public static final int MAX_DEPTH = 20;

    public static final String PATTERN = String.join(";",
            "maxdepth=" + MAX_DEPTH,
            "maxrefs=10000",
            "maxbytes=1048576",
            "maxarray=1048576",
            // our own value types
            "tn.fss.ferforge.common.dto.*",
            // JDK value types our values use
            "java.lang.String",
            "java.lang.Number",
            "java.lang.Long",
            "java.lang.Integer",
            "java.lang.Boolean",
            "java.lang.Enum",
            "java.lang.Record",
            "java.time.Ser",
            "java.util.ImmutableCollections$*",
            "java.util.CollSer",
            // CollSer checks an Object[] while reading an immutable list, and the filter checks an
            // array by its element type; java.lang.Object itself cannot run code, and each element
            // read into the array is still checked against this list
            "java.lang.Object",
            "java.util.ArrayList",
            // what RMI itself sends (stubs, object ids, leases) and our remote interface in stubs
            "java.rmi.server.*",
            "java.rmi.dgc.*",
            "java.rmi.Remote",
            "java.lang.reflect.Proxy",
            // the dynamic proxy class of an RMI stub (for example jdk.proxy2.$Proxy21); its handler
            // must still pass this list, and only RMI's own handler (java.rmi.server.*) does
            "jdk.proxy*",
            "tn.fss.ferforge.common.rmi.*",
            // exceptions RMI returns when a call fails on the network or on the server
            "java.lang.Throwable",
            "java.lang.Exception",
            "java.lang.RuntimeException",
            "java.lang.Error",
            "java.io.IOException",
            "java.rmi.*Exception",
            "java.rmi.ServerError",
            "java.lang.StackTraceElement",
            "java.util.Collections$EmptyList",
            "java.util.Collections$UnmodifiableRandomAccessList",
            "java.util.Collections$UnmodifiableList",
            "java.util.Collections$UnmodifiableCollection",
            "!*");

    private SerialFilters() {}

    /**
     * Every process calls this first, before any network code. If the JVM was started with
     * {@code -Djdk.serialFilter}, that value must be exactly {@link #PATTERN}; otherwise the filter
     * is installed here with {@code ObjectInputFilter.Config.setSerialFilter}, which the JDK allows
     * once, before any other filter is set. Either way the process never runs unprotected.
     */
    public static synchronized void installJvmFilter() {
        install(System.getProperty("jdk.serialFilter"), ObjectInputFilter.Config.getSerialFilter(),
                ObjectInputFilter.Config::setSerialFilter);
    }

    /**
     * The decision behind {@link #installJvmFilter}, apart from the JVM's global state, so tests can
     * check every case without setting the one filter a JVM may have.
     */
    static void install(String configured, ObjectInputFilter current, Consumer<ObjectInputFilter> setFilter) {
        if (configured != null) {
            check(configured);
        } else if (current == null) {
            setFilter.accept(filter());
        }
    }

    static void check(String configured) {
        if (!PATTERN.equals(configured)) {
            throw new IllegalStateException("start the JVM with -Djdk.serialFilter=" + PATTERN);
        }
    }

    /** The same allow-list as an {@link ObjectInputFilter}, for streams the code opens itself. */
    public static ObjectInputFilter filter() {
        return ObjectInputFilter.Config.createFilter(PATTERN);
    }
}
