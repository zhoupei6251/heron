package org.dromara.heron.content.source;

import org.dromara.heron.config.properties.HeronNetworkProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("出网代理配置")
class ApacheNewsTransportTest {

    private static HeronNetworkProperties props(String proxy, String... hosts) {
        HeronNetworkProperties properties = new HeronNetworkProperties();
        properties.setProxy(proxy);
        properties.setProxyHosts(new ArrayList<>(List.of(hosts)));
        return properties;
    }

    @Test
    void proxyOnlyMatchesConfiguredHosts() throws Exception {
        try (ApacheNewsTransport transport = new ApacheNewsTransport(props("http://127.0.0.1:7897", "pixabay.com"))) {
            assertTrue(transport.viaProxy("pixabay.com"));
            assertTrue(transport.viaProxy("PIXABAY.COM"), "主机比较不区分大小写");
            assertFalse(transport.viaProxy("api.openverse.org"), "不在清单内的域名不得走代理");
            assertFalse(transport.viaProxy(null));
        }
    }

    @Test
    void emptyProxyUrlKeepsEverythingDirect() throws Exception {
        try (ApacheNewsTransport transport = new ApacheNewsTransport(props("", "pixabay.com"))) {
            assertFalse(transport.viaProxy("pixabay.com"));
        }
    }

    @Test
    void invalidProxyConfigFailsAtStartup() {
        assertThrows(IllegalStateException.class, () -> new ApacheNewsTransport(props("https://127.0.0.1:7897")));
        assertThrows(IllegalStateException.class, () -> new ApacheNewsTransport(props("http://127.0.0.1")));
        assertThrows(IllegalStateException.class, () -> new ApacheNewsTransport(props("http://127.0.0.1:7897/path")));
    }

    @Test
    void probeReportsUnreachableProxyWithoutBlockingStartup() throws Exception {
        try (ApacheNewsTransport transport = new ApacheNewsTransport(props("http://127.0.0.1:9", "pixabay.com"))) {
            assertDoesNotThrow(transport::probeProxy);
        }
    }
}
