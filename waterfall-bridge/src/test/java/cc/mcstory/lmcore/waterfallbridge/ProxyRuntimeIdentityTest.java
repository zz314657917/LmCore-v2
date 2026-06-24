package cc.mcstory.lmcore.waterfallbridge;

import org.junit.Test;

import static org.junit.Assert.assertTrue;

public final class ProxyRuntimeIdentityTest {
    @Test
    public void formatsLightfallManifestVersionForDiagnostics() {
        ProxyRuntimeIdentity identity = ProxyRuntimeIdentity.of(
                "Waterfall",
                "git:Waterfall-Bootstrap:1.20-R0.2-SNAPSHOT:abc123",
                "Lightfall Bootstrap",
                "git:lightfall-Bootstrap:1.20-R0.2-SNAPSHOT:abcdef",
                "io.github.waterfallmc.waterfall.ProxyServer"
        );

        String line = identity.toDiagnosticLine();

        assertTrue(line.contains("proxy=Waterfall"));
        assertTrue(line.contains("version=git:Waterfall-Bootstrap:1.20-R0.2-SNAPSHOT:abc123"));
        assertTrue(line.contains("implementation=Lightfall Bootstrap git:lightfall-Bootstrap:1.20-R0.2-SNAPSHOT:abcdef"));
        assertTrue(line.contains("class=io.github.waterfallmc.waterfall.ProxyServer"));
    }

    @Test
    public void fallsBackWhenProxyRuntimeDoesNotExposeNameOrVersion() {
        ProxyRuntimeIdentity identity = ProxyRuntimeIdentity.detect(new Object());

        String line = identity.toLogLine();

        assertTrue(line.contains("proxy=unknown"));
        assertTrue(line.contains("version=unknown"));
        assertTrue(line.contains("class=java.lang.Object"));
    }
}
