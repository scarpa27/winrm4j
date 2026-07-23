package io.cloudsoft.winrm4j.client;

import static java.util.Objects.requireNonNull;

import org.apache.cxf.Bus;
import org.apache.cxf.bus.CXFBusFactory;
import org.apache.cxf.transport.http.asyncclient.AsyncHTTPConduit;
import org.apache.cxf.transport.http.asyncclient.AsyncHTTPConduitFactory;
import org.apache.cxf.transport.http.asyncclient.AsyncHTTPConduitFactory.UseAsyncPolicy;

/**
 * Standalone distribution variant that never consults the host application's
 * {@code META-INF/cxf} bus-factory configuration.
 */
public class WinRmClientContext {
    public static WinRmClientContext newInstance() {
        Bus bus = configureBus(new CXFBusFactory().createBus());
        return new WinRmClientContext(bus, true);
    }

    /**
     * Uses the given {@code bus}. The caller owns shutdown of this bus.
     *
     * @deprecated The standalone distribution cannot accept a host
     *             application's CXF bus. Use {@link #newInstance()}.
     */
    @Deprecated
    public static WinRmClientContext newInstance(Bus bus) {
        return new WinRmClientContext(bus, false);
    }

    static Bus configureBus(Bus bus) {
        bus.getProperties().put(AsyncHTTPConduit.USE_ASYNC, Boolean.TRUE);
        bus.getProperties().put(AsyncHTTPConduitFactory.USE_POLICY, UseAsyncPolicy.ALWAYS);
        return bus;
    }

    private final Bus bus;
    private final boolean cleanupBus;

    private WinRmClientContext(Bus bus, boolean cleanupBus) {
        this.bus = requireNonNull(bus, "bus");
        this.cleanupBus = cleanupBus;
    }

    public void shutdown() {
        if (cleanupBus) {
            bus.shutdown(true);
        }
    }

    Bus getBus() {
        return bus;
    }
}
