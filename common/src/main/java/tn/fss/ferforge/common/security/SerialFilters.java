package tn.fss.ferforge.common.security;

import java.io.ObjectInputFilter;

/**
 * The allow-list for every Java deserialization in the project (threat model T1).
 *
 * <p>Java deserialization of untrusted data can run code through "gadget chains". RMI reads
 * serialized objects from the network, so every process sets this filter on the command line with
 * {@code -Djdk.serialFilter=<PATTERN>}: Oracle's documentation states that setting the property with
 * {@code System.setProperty} does not set the filter. The filter is also applied directly to streams
 * that the code opens itself.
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
            "java.util.ArrayList",
            // what RMI itself sends (stubs, object ids, leases)
            "java.rmi.server.*",
            "java.rmi.dgc.*",
            "java.rmi.Remote",
            "java.lang.reflect.Proxy",
            "!*");

    private SerialFilters() {}

    /** The same allow-list as an {@link ObjectInputFilter}, for streams the code opens itself. */
    public static ObjectInputFilter filter() {
        return ObjectInputFilter.Config.createFilter(PATTERN);
    }
}
