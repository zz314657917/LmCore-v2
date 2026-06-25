package cc.mcstory.lmcore.internal.playerdirectory;

import cc.mcstory.lmcore.api.PlayerDirectoryEntry;
import cc.mcstory.lmcore.api.ServerIdentityService;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import static org.junit.Assert.assertEquals;

public final class DefaultPlayerDirectoryServiceTest {
    private static final String VALID_SECRET = "0123456789abcdef0123456789abcdef";

    @Test
    public void mainThreadListUsesCacheOrLocalFallbackAndRefreshesBridgeAsync() {
        final PlayerDirectoryEntry local = new PlayerDirectoryEntry(
                UUID.fromString("00000000-0000-0000-0000-000000000101"),
                "local-player",
                "local-server");
        final PlayerDirectoryEntry remote = new PlayerDirectoryEntry(
                UUID.fromString("00000000-0000-0000-0000-000000000102"),
                "remote-player",
                "remote-server");
        final AtomicInteger bridgeCalls = new AtomicInteger();
        final List<Runnable> pendingAsync = new ArrayList<Runnable>();

        DefaultPlayerDirectoryService service = new DefaultPlayerDirectoryService(
                null,
                new TestServerIdentity("local-server"),
                new BooleanSupplier() {
                    @Override
                    public boolean getAsBoolean() {
                        return true;
                    }
                },
                new DefaultPlayerDirectoryService.DirectorySource() {
                    @Override
                    public List<PlayerDirectoryEntry> list() {
                        return Collections.singletonList(local);
                    }
                },
                new DefaultPlayerDirectoryService.DirectorySource() {
                    @Override
                    public List<PlayerDirectoryEntry> list() {
                        bridgeCalls.incrementAndGet();
                        return Collections.singletonList(remote);
                    }
                },
                new DefaultPlayerDirectoryService.AsyncRunner() {
                    @Override
                    public void run(Runnable task) {
                        pendingAsync.add(task);
                    }
                });
        YamlConfiguration config = new YamlConfiguration();
        config.set("server.proxy-bridge.enabled", true);
        config.set("server.proxy-bridge.shared-secret", VALID_SECRET);
        config.set("server.proxy-bridge.player-directory-cache-ttl-ms", 5000);
        service.reload(config);

        List<PlayerDirectoryEntry> first = service.listOnlinePlayers();

        assertEquals("local-player", first.get(0).getPlayerName());
        assertEquals(0, bridgeCalls.get());
        assertEquals(1, pendingAsync.size());

        pendingAsync.remove(0).run();
        List<PlayerDirectoryEntry> second = service.listOnlinePlayers();

        assertEquals(1, bridgeCalls.get());
        assertEquals("remote-player", second.get(0).getPlayerName());
        assertEquals(0, pendingAsync.size());
    }

    @Test
    public void disabledBridgeUsesInjectedLocalSource() {
        final PlayerDirectoryEntry local = new PlayerDirectoryEntry(
                UUID.fromString("00000000-0000-0000-0000-000000000201"),
                "local-only",
                "local-server");
        DefaultPlayerDirectoryService service = newService(
                false,
                new DefaultPlayerDirectoryService.DirectorySource() {
                    @Override
                    public List<PlayerDirectoryEntry> list() {
                        return Collections.singletonList(local);
                    }
                },
                new DefaultPlayerDirectoryService.DirectorySource() {
                    @Override
                    public List<PlayerDirectoryEntry> list() {
                        throw new AssertionError("bridge source should not be called");
                    }
                },
                new DefaultPlayerDirectoryService.AsyncRunner() {
                    @Override
                    public void run(Runnable task) {
                        throw new AssertionError("async runner should not be called");
                    }
                });
        YamlConfiguration config = new YamlConfiguration();
        config.set("server.proxy-bridge.enabled", false);
        service.reload(config);

        List<PlayerDirectoryEntry> players = service.listOnlinePlayers();

        assertEquals(1, players.size());
        assertEquals("local-only", players.get(0).getPlayerName());
    }

    @Test
    public void failedAsyncRefreshScheduleCanBeRetried() {
        final PlayerDirectoryEntry local = new PlayerDirectoryEntry(
                UUID.fromString("00000000-0000-0000-0000-000000000301"),
                "local-player",
                "local-server");
        final PlayerDirectoryEntry remote = new PlayerDirectoryEntry(
                UUID.fromString("00000000-0000-0000-0000-000000000302"),
                "remote-player",
                "remote-server");
        final AtomicInteger runCalls = new AtomicInteger();
        final AtomicInteger bridgeCalls = new AtomicInteger();
        final List<Runnable> pendingAsync = new ArrayList<Runnable>();
        DefaultPlayerDirectoryService service = newService(
                true,
                new DefaultPlayerDirectoryService.DirectorySource() {
                    @Override
                    public List<PlayerDirectoryEntry> list() {
                        return Collections.singletonList(local);
                    }
                },
                new DefaultPlayerDirectoryService.DirectorySource() {
                    @Override
                    public List<PlayerDirectoryEntry> list() {
                        bridgeCalls.incrementAndGet();
                        return Collections.singletonList(remote);
                    }
                },
                new DefaultPlayerDirectoryService.AsyncRunner() {
                    @Override
                    public void run(Runnable task) {
                        if (runCalls.incrementAndGet() == 1) {
                            throw new RuntimeException("scheduler unavailable");
                        }
                        pendingAsync.add(task);
                    }
                });
        YamlConfiguration config = new YamlConfiguration();
        config.set("server.proxy-bridge.enabled", true);
        config.set("server.proxy-bridge.shared-secret", VALID_SECRET);
        config.set("server.proxy-bridge.player-directory-cache-ttl-ms", 5000);
        service.reload(config);

        assertEquals("local-player", service.listOnlinePlayers().get(0).getPlayerName());
        assertEquals("local-player", service.listOnlinePlayers().get(0).getPlayerName());
        assertEquals(2, runCalls.get());
        assertEquals(1, pendingAsync.size());

        pendingAsync.remove(0).run();
        assertEquals(1, bridgeCalls.get());
        assertEquals("remote-player", service.listOnlinePlayers().get(0).getPlayerName());
    }

    @Test
    public void shortBridgeSecretFallsBackToLocalWithoutCallingBridge() {
        final PlayerDirectoryEntry local = new PlayerDirectoryEntry(
                UUID.fromString("00000000-0000-0000-0000-000000000401"),
                "local-short-secret",
                "local-server");
        DefaultPlayerDirectoryService service = newService(
                false,
                new DefaultPlayerDirectoryService.DirectorySource() {
                    @Override
                    public List<PlayerDirectoryEntry> list() {
                        return Collections.singletonList(local);
                    }
                },
                new DefaultPlayerDirectoryService.DirectorySource() {
                    @Override
                    public List<PlayerDirectoryEntry> list() {
                        throw new AssertionError("bridge source should not be called with an invalid secret");
                    }
                },
                new DefaultPlayerDirectoryService.AsyncRunner() {
                    @Override
                    public void run(Runnable task) {
                        throw new AssertionError("async runner should not be called");
                    }
                });
        YamlConfiguration config = new YamlConfiguration();
        config.set("server.proxy-bridge.enabled", true);
        config.set("server.proxy-bridge.shared-secret", "short");
        service.reload(config);

        List<PlayerDirectoryEntry> players = service.listOnlinePlayers();

        assertEquals(1, players.size());
        assertEquals("local-short-secret", players.get(0).getPlayerName());
        assertEquals(true, service.statusMessage().contains("shorter than"));
    }

    private DefaultPlayerDirectoryService newService(boolean primaryThread,
                                                     DefaultPlayerDirectoryService.DirectorySource localSource,
                                                     DefaultPlayerDirectoryService.DirectorySource bridgeSource,
                                                     DefaultPlayerDirectoryService.AsyncRunner asyncRunner) {
        final boolean primary = primaryThread;
        return new DefaultPlayerDirectoryService(
                null,
                new TestServerIdentity("local-server"),
                new BooleanSupplier() {
                    @Override
                    public boolean getAsBoolean() {
                        return primary;
                    }
                },
                localSource,
                bridgeSource,
                asyncRunner);
    }

    private static final class TestServerIdentity implements ServerIdentityService {
        private final String serverId;

        private TestServerIdentity(String serverId) {
            this.serverId = serverId;
        }

        @Override
        public String serverId() {
            return serverId;
        }

        @Override
        public String serverGroup() {
            return "default";
        }

        @Override
        public String serverDisplayName() {
            return serverId;
        }

        @Override
        public String statusMessage() {
            return "test";
        }
    }
}
