package tn.fss.ferforge.server.rmi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.Serializable;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.rmi.Remote;
import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.UnicastRemoteObject;
import java.security.Security;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Threat model T1 and T78, ASVS v5.0.0-1.5.2: the RMI registry reads only the classes on the JDK's
 * own allow-list, and the project never loosens the registry or distributed garbage collector filters.
 */
class RegistryFilterTest {

    /** A remote interface for the test's objects. */
    public interface Echo extends Remote {
        String echo(String text) throws RemoteException;
    }

    /** An invocation handler of our own: Serializable, but on no allow-list. */
    static final class Smuggled implements InvocationHandler, Serializable {
        @Override
        public Object invoke(Object proxy, java.lang.reflect.Method method, Object[] args) {
            return "smuggled";
        }
    }

    static final class RealEcho extends UnicastRemoteObject implements Echo {
        RealEcho() throws RemoteException {
            super(0);
        }

        @Override
        public String echo(String text) {
            return text;
        }
    }

    private static int freePort() throws Exception {
        try (java.net.ServerSocket socket = new java.net.ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    @Test
    void theRegistryRefusesAnObjectOutsideItsAllowListAndTakesARealStub() throws Exception {
        int port = freePort();
        Registry registry = LocateRegistry.createRegistry(port);
        RealEcho real = new RealEcho();
        try {
            Registry client = LocateRegistry.getRegistry("127.0.0.1", port);
            Echo smuggled = (Echo) Proxy.newProxyInstance(Echo.class.getClassLoader(), new Class<?>[] {Echo.class}, new Smuggled());
            assertThrows(RemoteException.class, () -> client.bind("smuggled", smuggled));
            // the decisive check: whatever the client could read of the error, the registry holds nothing
            assertFalse(Arrays.asList(client.list()).contains("smuggled"), "the registry never read the smuggled handler");
            client.bind("real", real);
            assertEquals(List.of("real"), Arrays.asList(client.list()), "a real stub passes the same filter");
        } finally {
            UnicastRemoteObject.unexportObject(real, true);
            UnicastRemoteObject.unexportObject(registry, true);
        }
    }

    @Test
    void noFilterOfTheRegistryOrTheGarbageCollectorIsLoosened() {
        // each property is asked before the JDK's own allow-list; a "*" there would let everything in
        for (String name : new String[] {"sun.rmi.registry.registryFilter", "sun.rmi.transport.dgcFilter"}) {
            assertNull(System.getProperty(name), name);
            assertNull(Security.getProperty(name), name);
        }
    }
}
