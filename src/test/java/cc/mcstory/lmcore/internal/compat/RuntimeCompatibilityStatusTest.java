package cc.mcstory.lmcore.internal.compat;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public final class RuntimeCompatibilityStatusTest {
    @Test
    public void parsesJavaMajorVersions() {
        assertEquals(8, RuntimeCompatibilityStatus.parseJavaMajor("1.8.0_372"));
        assertEquals(17, RuntimeCompatibilityStatus.parseJavaMajor("17.0.10"));
        assertEquals(21, RuntimeCompatibilityStatus.parseJavaMajor("21"));
        assertEquals(-1, RuntimeCompatibilityStatus.parseJavaMajor(""));
        assertEquals(-1, RuntimeCompatibilityStatus.parseJavaMajor(null));
    }

    @Test
    public void summaryKeepsSingleJarCompatibilityContractVisible() {
        String summary = RuntimeCompatibilityStatus.summary(
                "17.0.10",
                "1.20.1-R0.1-SNAPSHOT",
                false,
                true,
                "source=waterfall-bridge, bridge-enabled=true, endpoint=127.0.0.1:19132, server-id=cell-06, server-group=survival, last-error=none",
                "bridge available, endpoint=127.0.0.1:19132, count=2");

        assertTrue(summary.contains("bytecode-target=Java 8"));
        assertTrue(summary.contains("runtime-readiness=java17-plus"));
        assertTrue(summary.contains("bytecode-loadable-on-java17=true"));
        assertTrue(summary.contains("strategy=single-jar dual-version"));
        assertTrue(summary.contains("split-artifact=reserved"));
        assertTrue(summary.contains("bukkit=1.20.1-R0.1-SNAPSHOT"));
        assertTrue(summary.contains("bukkit-mode=modern"));
        assertTrue(summary.contains("modern=true"));
        assertTrue(summary.contains("proxy-identity=ready"));
        assertTrue(summary.contains("proxy-source=waterfall-bridge"));
        assertTrue(summary.contains("proxy-server=cell-06/survival"));
        assertTrue(summary.contains("proxy-directory=ready"));
    }

    @Test
    public void linesExplainBridgeDegradedAndJava8RuntimeReadiness() {
        List<String> lines = RuntimeCompatibilityStatus.lines(
                null,
                "source=config, bridge-enabled=true, endpoint=127.0.0.1:19132, server-id=default, server-group=default, last-error=INVALID_CONFIG:secret missing",
                "bridge fallback to local, server.proxy-bridge shared secret is shorter than 32 UTF-8 bytes, count=1");

        String output = lines.toString();
        assertTrue(output.contains("Bukkit compatibility: unavailable"));
        assertTrue(output.contains("Proxy bridge identity: readiness=misconfigured"));
        assertTrue(output.contains("source=config"));
        assertTrue(output.contains("server=default/default"));
        assertTrue(output.contains("Proxy bridge player directory: readiness=misconfigured"));
    }
}
