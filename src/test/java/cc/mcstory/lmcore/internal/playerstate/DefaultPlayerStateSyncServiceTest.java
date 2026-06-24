package cc.mcstory.lmcore.internal.playerstate;

import cc.mcstory.lmcore.api.DatabaseRegistryService;
import cc.mcstory.lmcore.api.DatabaseService;
import cc.mcstory.lmcore.api.JsonService;
import cc.mcstory.lmcore.api.PlayerStateHandle;
import cc.mcstory.lmcore.api.PlayerStateLoadState;
import cc.mcstory.lmcore.api.PlayerStateSaveResult;
import cc.mcstory.lmcore.api.PlayerStateSelftestResult;
import cc.mcstory.lmcore.api.PlayerStateStore;
import cc.mcstory.lmcore.api.PlayerStateSyncOptions;
import cc.mcstory.lmcore.api.RedisEventEnvelope;
import cc.mcstory.lmcore.api.RedisEventHandler;
import cc.mcstory.lmcore.api.RedisEventService;
import cc.mcstory.lmcore.api.RedisSubscription;
import cc.mcstory.lmcore.api.ServerIdentityService;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.bukkit.configuration.file.YamlConfiguration;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;
import java.util.function.BooleanSupplier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class DefaultPlayerStateSyncServiceTest {

    private static final UUID PLAYER_ID = UUID.fromString("00000000-0000-0000-0000-000000000123");

    private String jdbcUrl;
    private TestDatabaseRegistry databases;
    private FakeRedisEventService redis;
    private JsonService json;

    @Before
    public void setUp() throws Exception {
        jdbcUrl = "jdbc:h2:mem:playerstate-" + System.nanoTime() + ";MODE=MySQL;DB_CLOSE_DELAY=-1";
        databases = new TestDatabaseRegistry(jdbcUrl);
        redis = new FakeRedisEventService();
        json = new TestJsonService();
        initializeSkillLevelTable(jdbcUrl);
    }

    @After
    public void tearDown() {
        if (databases != null) {
            databases.close();
        }
    }

    @Test
    public void registerFailFastThrowsWhenDatabaseUnavailable() {
        DefaultPlayerStateSyncService service = new DefaultPlayerStateSyncService(
                fakePlugin("LmCore"),
                databases.unavailable(),
                new TestServerIdentity("server-a"),
                redis,
                json
        );

        assertThrows(IllegalStateException.class, () -> service.register(
                fakePlugin("LmSkillView"),
                new SkillLevelsStore(),
                new PlayerStateSyncOptions("skill-upgrade-levels", false, true, 3000L)
        ));
    }

    @Test
    public void latestSessionWinsAndOldWriterIsRejected() throws Exception {
        DefaultPlayerStateSyncService serverA = new DefaultPlayerStateSyncService(
                fakePlugin("LmCoreA"),
                databases,
                new TestServerIdentity("server-a"),
                redis,
                json
        );
        DefaultPlayerStateSyncService serverB = new DefaultPlayerStateSyncService(
                fakePlugin("LmCoreB"),
                databases,
                new TestServerIdentity("server-b"),
                redis,
                json
        );
        PlayerStateSyncOptions options = new PlayerStateSyncOptions("skill-upgrade-levels", false, true, 3000L);
        PlayerStateHandle<Map<String, Integer>> handleA = serverA.register(fakePlugin("LmSkillView"), new SkillLevelsStore(), options);
        PlayerStateHandle<Map<String, Integer>> handleB = serverB.register(fakePlugin("LmSkillView"), new SkillLevelsStore(), options);

        assertEquals(PlayerStateLoadState.READY, handleA.ensureLoaded(PLAYER_ID).get(5, TimeUnit.SECONDS));
        assertEquals(PlayerStateLoadState.READY, handleB.ensureLoaded(PLAYER_ID).get(5, TimeUnit.SECONDS));

        Map<String, Integer> first = new HashMap<String, Integer>();
        first.put("alpha", 2);
        handleA.setSnapshot(PLAYER_ID, first);
        assertEquals(PlayerStateSaveResult.DATA_NOT_READY, handleA.save(PLAYER_ID).get(5, TimeUnit.SECONDS));
        assertEquals(PlayerStateLoadState.NOT_REQUESTED, handleA.loadState(PLAYER_ID));

        Map<String, Integer> second = new HashMap<String, Integer>();
        second.put("alpha", 4);
        handleB.setSnapshot(PLAYER_ID, second);
        assertEquals(PlayerStateSaveResult.SUCCESS, handleB.save(PLAYER_ID).get(5, TimeUnit.SECONDS));
        assertEquals(4, readLevel("alpha"));
    }

    @Test
    public void targetTakeoverIncrementsLeaseEpoch() throws Exception {
        DefaultPlayerStateSyncService serverA = new DefaultPlayerStateSyncService(
                fakePlugin("LmCoreA"),
                databases,
                new TestServerIdentity("server-a"),
                redis,
                json
        );
        DefaultPlayerStateSyncService serverB = new DefaultPlayerStateSyncService(
                fakePlugin("LmCoreB"),
                databases,
                new TestServerIdentity("server-b"),
                redis,
                json
        );
        PlayerStateSyncOptions options = new PlayerStateSyncOptions("skill-upgrade-levels", false, true, 3000L, 10L, 500L);
        PlayerStateHandle<Map<String, Integer>> handleA = serverA.register(fakePlugin("LmSkillView"), new SkillLevelsStore(), options);
        PlayerStateHandle<Map<String, Integer>> handleB = serverB.register(fakePlugin("LmSkillView"), new SkillLevelsStore(), options);

        assertEquals(PlayerStateLoadState.READY, handleA.ensureLoaded(PLAYER_ID).get(5, TimeUnit.SECONDS));
        long firstEpoch = readLeaseEpoch(PLAYER_ID);
        backdateSessionTouchedAt(PLAYER_ID, System.currentTimeMillis() - 10_000L);

        assertEquals(PlayerStateLoadState.READY, handleB.ensureLoaded(PLAYER_ID).get(5, TimeUnit.SECONDS));

        assertTrue("takeover should increment lease_epoch", readLeaseEpoch(PLAYER_ID) > firstEpoch);
        assertEquals("server-b", readSessionOwner(PLAYER_ID));
    }

    @Test
    public void remoteSaveMarksOtherHandleStaleWhenRedisEnabled() throws Exception {
        DefaultPlayerStateSyncService serverA = new DefaultPlayerStateSyncService(
                fakePlugin("LmCoreA"),
                databases,
                new TestServerIdentity("server-a"),
                redis,
                json
        );
        DefaultPlayerStateSyncService serverB = new DefaultPlayerStateSyncService(
                fakePlugin("LmCoreB"),
                databases,
                new TestServerIdentity("server-b"),
                redis,
                json
        );
        PlayerStateSyncOptions options = new PlayerStateSyncOptions("skill-upgrade-levels", true, true, 3000L);
        PlayerStateHandle<Map<String, Integer>> handleA = serverA.register(fakePlugin("LmSkillView"), new SkillLevelsStore(), options);
        PlayerStateHandle<Map<String, Integer>> handleB = serverB.register(fakePlugin("LmSkillView"), new SkillLevelsStore(), options);

        assertEquals(PlayerStateLoadState.READY, handleA.ensureLoaded(PLAYER_ID).get(5, TimeUnit.SECONDS));
        assertEquals(PlayerStateLoadState.READY, handleB.ensureLoaded(PLAYER_ID).get(5, TimeUnit.SECONDS));
        assertEquals(PlayerStateLoadState.NOT_REQUESTED, handleA.loadState(PLAYER_ID));

        Map<String, Integer> update = new HashMap<String, Integer>();
        update.put("beta", 7);
        handleB.setSnapshot(PLAYER_ID, update);
        assertEquals(PlayerStateSaveResult.SUCCESS, handleB.save(PLAYER_ID).get(5, TimeUnit.SECONDS));

        assertEquals(PlayerStateLoadState.NOT_REQUESTED, handleA.loadState(PLAYER_ID));
        assertTrue(serverA.statusMessage().contains("registered-handles=1"));
    }

    @Test
    public void remoteLoadWaitsForDirtyOwnerToFlushBeforeTakeover() throws Exception {
        DefaultPlayerStateSyncService serverA = new DefaultPlayerStateSyncService(
                fakePlugin("LmCoreA"),
                databases,
                new TestServerIdentity("server-a"),
                redis,
                json
        );
        DefaultPlayerStateSyncService serverB = new DefaultPlayerStateSyncService(
                fakePlugin("LmCoreB"),
                databases,
                new TestServerIdentity("server-b"),
                redis,
                json
        );
        PlayerStateSyncOptions options = new PlayerStateSyncOptions("skill-upgrade-levels", true, true, 3000L);
        PlayerStateHandle<Map<String, Integer>> handleA = serverA.register(fakePlugin("LmSkillView"), new SkillLevelsStore(), options);
        PlayerStateHandle<Map<String, Integer>> handleB = serverB.register(fakePlugin("LmSkillView"), new SkillLevelsStore(), options);

        assertEquals(PlayerStateLoadState.READY, handleA.ensureLoaded(PLAYER_ID).get(5, TimeUnit.SECONDS));
        Map<String, Integer> updated = new HashMap<String, Integer>();
        updated.put("delta", 13);
        handleA.setSnapshot(PLAYER_ID, updated);

        assertEquals(PlayerStateLoadState.READY, handleB.ensureLoaded(PLAYER_ID).get(5, TimeUnit.SECONDS));
        assertEquals(13, readLevel("delta"));
        assertEquals(13, handleB.snapshot(PLAYER_ID).get("delta").intValue());
        assertEquals(PlayerStateLoadState.NOT_REQUESTED, handleA.loadState(PLAYER_ID));
    }

    @Test
    public void releaseAllFlushesDirtySnapshotsBeforeRemovingLocalState() throws Exception {
        DefaultPlayerStateSyncService service = new DefaultPlayerStateSyncService(
                fakePlugin("LmCore"),
                databases,
                new TestServerIdentity("server-a"),
                redis,
                json
        );
        PlayerStateHandle<Map<String, Integer>> handle = service.register(
                fakePlugin("LmSkillView"),
                new SkillLevelsStore(),
                new PlayerStateSyncOptions("skill-upgrade-levels", true, true, 3000L)
        );

        assertEquals(PlayerStateLoadState.READY, handle.ensureLoaded(PLAYER_ID).get(5, TimeUnit.SECONDS));
        Map<String, Integer> updated = new HashMap<String, Integer>();
        updated.put("epsilon", 21);
        handle.setSnapshot(PLAYER_ID, updated);

        assertTrue(service.releaseAll(PLAYER_ID, true, 5000L));
        assertEquals(21, readLevel("epsilon"));
        assertEquals(PlayerStateLoadState.NOT_REQUESTED, handle.loadState(PLAYER_ID));
    }

    @Test
    public void releaseAllReturnsFalseWhenDirtySaveFails() throws Exception {
        DatabaseRegistryService faultyRegistry = new SingleServiceDatabaseRegistry(
                new FaultInjectingDatabaseService(
                        new TestDatabaseService(jdbcUrl, true),
                        "INSERT INTO lmcore_player_state_revision",
                        new SQLException("simulated revision insert failure", "08006")
                )
        );
        DefaultPlayerStateSyncService service = new DefaultPlayerStateSyncService(
                fakePlugin("LmCore"),
                faultyRegistry,
                new TestServerIdentity("server-a"),
                redis,
                json
        );
        PlayerStateHandle<Map<String, Integer>> handle = service.register(
                fakePlugin("LmSkillView"),
                new SkillLevelsStore(),
                new PlayerStateSyncOptions("skill-upgrade-levels", false, true, 3000L)
        );

        assertEquals(PlayerStateLoadState.READY, handle.ensureLoaded(PLAYER_ID).get(5, TimeUnit.SECONDS));
        Map<String, Integer> update = new HashMap<String, Integer>();
        update.put("theta", 89);
        handle.setSnapshot(PLAYER_ID, update);

        assertTrue(!service.releaseAll(PLAYER_ID, true, 5000L));
        assertEquals(-1, readLevel("theta"));
        assertEquals(PlayerStateLoadState.FAILED, handle.loadState(PLAYER_ID));
    }

    @Test
    public void releaseAllReturnsFalseWhenDirtySnapshotIsAlreadyStale() throws Exception {
        DefaultPlayerStateSyncService service = new DefaultPlayerStateSyncService(
                fakePlugin("LmCore"),
                databases,
                new TestServerIdentity("server-a"),
                redis,
                json
        );
        PlayerStateHandle<Map<String, Integer>> handle = service.register(
                fakePlugin("LmSkillView"),
                new SkillLevelsStore(),
                new PlayerStateSyncOptions("skill-upgrade-levels", false, true, 3000L)
        );

        assertEquals(PlayerStateLoadState.READY, handle.ensureLoaded(PLAYER_ID).get(5, TimeUnit.SECONDS));
        replaceSession(PLAYER_ID, "00000000-0000-0000-0000-00000000beef", "server-b");
        Map<String, Integer> update = new HashMap<String, Integer>();
        update.put("stale-release", 144);
        handle.setSnapshot(PLAYER_ID, update);

        assertTrue(!service.releaseAll(PLAYER_ID, true, 5000L));
        assertEquals(PlayerStateLoadState.STALE, handle.loadState(PLAYER_ID));
        assertEquals("00000000-0000-0000-0000-00000000beef", readSessionId(PLAYER_ID));
        assertEquals(-1, readLevel("stale-release"));
    }

    @Test
    public void selftestCoversEnsureSaveFlushReleaseAndCleansMarker() throws Exception {
        DefaultPlayerStateSyncService service = new DefaultPlayerStateSyncService(
                fakePlugin("LmCore"),
                databases,
                new TestServerIdentity("server-a"),
                redis,
                json
        );

        PlayerStateSelftestResult result = service.selftest(PLAYER_ID, 5000L);

        assertTrue(result.isSuccess());
        assertEquals(PlayerStateLoadState.READY, result.getEnsureState());
        assertEquals(PlayerStateSaveResult.SUCCESS, result.getSaveResult());
        assertTrue(result.isFlushSucceeded());
        assertTrue(result.isPersisted());
        assertTrue(result.isReleaseSucceeded());
        assertTrue(result.isCleanupSucceeded());
        assertEquals("LmCore", result.getPluginKey());
        assertEquals("lmcore-selftest", result.getStateKey());
        assertEquals(0, countSelftestRows(PLAYER_ID));
        assertNull(readSessionId(PLAYER_ID));
    }

    @Test
    public void selftestDoesNotReleaseBusinessHandles() throws Exception {
        DefaultPlayerStateSyncService service = new DefaultPlayerStateSyncService(
                fakePlugin("LmCore"),
                databases,
                new TestServerIdentity("server-a"),
                redis,
                json
        );
        PlayerStateHandle<Map<String, Integer>> handle = service.register(
                fakePlugin("LmSkillView"),
                new SkillLevelsStore(),
                new PlayerStateSyncOptions("skill-upgrade-levels", false, true, 3000L)
        );
        assertEquals(PlayerStateLoadState.READY, handle.ensureLoaded(PLAYER_ID).get(5, TimeUnit.SECONDS));
        Map<String, Integer> update = new HashMap<String, Integer>();
        update.put("business", 7);
        handle.setSnapshot(PLAYER_ID, update);

        PlayerStateSelftestResult result = service.selftest(PLAYER_ID, 5000L);

        assertTrue(result.isSuccess());
        assertEquals(PlayerStateLoadState.READY, handle.loadState(PLAYER_ID));
        assertTrue(handle.snapshot(PLAYER_ID).containsKey("business"));
        assertNotNull(readSessionId(PLAYER_ID));
        assertEquals(0, countSelftestRows(PLAYER_ID));
    }

    @Test
    public void releaseAllReturnsFalseWhenSessionDeleteCannotReachDatabase() throws Exception {
        MutableDatabaseRegistry mutableRegistry = new MutableDatabaseRegistry(new TestDatabaseService(jdbcUrl, true));
        DefaultPlayerStateSyncService service = new DefaultPlayerStateSyncService(
                fakePlugin("LmCore"),
                mutableRegistry,
                new TestServerIdentity("server-a"),
                redis,
                json
        );
        PlayerStateHandle<Map<String, Integer>> handle = service.register(
                fakePlugin("LmSkillView"),
                new SkillLevelsStore(),
                new PlayerStateSyncOptions("skill-upgrade-levels", false, true, 3000L)
        );

        assertEquals(PlayerStateLoadState.READY, handle.ensureLoaded(PLAYER_ID).get(5, TimeUnit.SECONDS));
        mutableRegistry.use(new TestDatabaseService(jdbcUrl, false));

        assertTrue(!service.releaseAll(PLAYER_ID, false, 5000L));
        assertEquals(PlayerStateLoadState.READY, handle.loadState(PLAYER_ID));
    }

    @Test
    public void releaseAllTimeoutDoesNotReleaseSessionAfterBackgroundSaveCompletes() throws Exception {
        CountDownLatch replaceStarted = new CountDownLatch(1);
        CountDownLatch releaseReplace = new CountDownLatch(1);
        DefaultPlayerStateSyncService service = new DefaultPlayerStateSyncService(
                fakePlugin("LmCore"),
                databases,
                new TestServerIdentity("server-a"),
                redis,
                json
        );
        PlayerStateHandle<Map<String, Integer>> handle = service.register(
                fakePlugin("LmSkillView"),
                new BlockingReplaceSkillLevelsStore(replaceStarted, releaseReplace),
                new PlayerStateSyncOptions("skill-upgrade-levels", false, true, 3000L)
        );

        assertEquals(PlayerStateLoadState.READY, handle.ensureLoaded(PLAYER_ID).get(5, TimeUnit.SECONDS));
        Map<String, Integer> update = new HashMap<String, Integer>();
        update.put("timeout-release", 233);
        handle.setSnapshot(PLAYER_ID, update);

        assertTrue(!service.releaseAll(PLAYER_ID, true, 50L));
        assertTrue(replaceStarted.await(5, TimeUnit.SECONDS));
        releaseReplace.countDown();
        Thread.sleep(250L);

        assertNotNull(readSessionId(PLAYER_ID));
        assertEquals(233, readLevel("timeout-release"));
        assertEquals(PlayerStateLoadState.READY, handle.loadState(PLAYER_ID));
    }

    @Test
    public void snapshotUpdateDuringInFlightSaveIsPersistedByNextSave() throws Exception {
        CountDownLatch replaceStarted = new CountDownLatch(1);
        CountDownLatch releaseReplace = new CountDownLatch(1);
        DefaultPlayerStateSyncService service = new DefaultPlayerStateSyncService(
                fakePlugin("LmCore"),
                databases,
                new TestServerIdentity("server-a"),
                redis,
                json
        );
        PlayerStateHandle<Map<String, Integer>> handle = service.register(
                fakePlugin("LmSkillView"),
                new BlockingReplaceSkillLevelsStore(replaceStarted, releaseReplace),
                new PlayerStateSyncOptions("skill-upgrade-levels", false, true, 3000L)
        );

        assertEquals(PlayerStateLoadState.READY, handle.ensureLoaded(PLAYER_ID).get(5, TimeUnit.SECONDS));
        Map<String, Integer> first = new HashMap<String, Integer>();
        first.put("alpha", 1);
        handle.setSnapshot(PLAYER_ID, first);
        java.util.concurrent.CompletableFuture<PlayerStateSaveResult> firstSave = handle.save(PLAYER_ID);
        assertTrue(replaceStarted.await(5, TimeUnit.SECONDS));

        Map<String, Integer> second = new HashMap<String, Integer>();
        second.put("alpha", 2);
        second.put("beta", 3);
        handle.setSnapshot(PLAYER_ID, second);
        java.util.concurrent.CompletableFuture<PlayerStateSaveResult> secondSave = handle.save(PLAYER_ID);

        releaseReplace.countDown();
        assertEquals(PlayerStateSaveResult.SUCCESS, firstSave.get(5, TimeUnit.SECONDS));
        assertEquals(PlayerStateSaveResult.SUCCESS, secondSave.get(5, TimeUnit.SECONDS));
        assertEquals(2, readLevel("alpha"));
        assertEquals(3, readLevel("beta"));
    }

    @Test
    public void releaseAllTimeoutDoesNotDeleteSessionAfterBlockedDeleteCompletes() throws Exception {
        CountDownLatch deleteStarted = new CountDownLatch(1);
        CountDownLatch unblockDelete = new CountDownLatch(1);
        MutableDatabaseRegistry mutableRegistry = new MutableDatabaseRegistry(
                new BlockingDeleteDatabaseService(new TestDatabaseService(jdbcUrl, true), deleteStarted, unblockDelete)
        );
        DefaultPlayerStateSyncService service = new DefaultPlayerStateSyncService(
                fakePlugin("LmCore"),
                mutableRegistry,
                new TestServerIdentity("server-a"),
                redis,
                json
        );
        PlayerStateHandle<Map<String, Integer>> handle = service.register(
                fakePlugin("LmSkillView"),
                new SkillLevelsStore(),
                new PlayerStateSyncOptions("skill-upgrade-levels", false, true, 3000L)
        );

        assertEquals(PlayerStateLoadState.READY, handle.ensureLoaded(PLAYER_ID).get(5, TimeUnit.SECONDS));

        assertTrue(!service.releaseAll(PLAYER_ID, false, 50L));
        assertTrue(deleteStarted.await(5, TimeUnit.SECONDS));
        unblockDelete.countDown();
        Thread.sleep(250L);

        assertNotNull(readSessionId(PLAYER_ID));
        assertEquals(PlayerStateLoadState.READY, handle.loadState(PLAYER_ID));
    }

    @Test
    public void oldSourceReleaseAfterTakeoverCannotDeleteTargetSession() throws Exception {
        DefaultPlayerStateSyncService serverA = new DefaultPlayerStateSyncService(
                fakePlugin("LmCoreA"),
                databases,
                new TestServerIdentity("server-a"),
                redis,
                json
        );
        DefaultPlayerStateSyncService serverB = new DefaultPlayerStateSyncService(
                fakePlugin("LmCoreB"),
                databases,
                new TestServerIdentity("server-b"),
                redis,
                json
        );
        PlayerStateSyncOptions options = new PlayerStateSyncOptions("skill-upgrade-levels", false, true, 3000L, 10L, 500L);
        PlayerStateHandle<Map<String, Integer>> handleA = serverA.register(fakePlugin("LmSkillView"), new SkillLevelsStore(), options);
        PlayerStateHandle<Map<String, Integer>> handleB = serverB.register(fakePlugin("LmSkillView"), new SkillLevelsStore(), options);

        assertEquals(PlayerStateLoadState.READY, handleA.ensureLoaded(PLAYER_ID).get(5, TimeUnit.SECONDS));
        backdateSessionTouchedAt(PLAYER_ID, System.currentTimeMillis() - 10_000L);
        assertEquals(PlayerStateLoadState.READY, handleB.ensureLoaded(PLAYER_ID).get(5, TimeUnit.SECONDS));
        String targetSessionId = readSessionId(PLAYER_ID);

        assertTrue(!serverA.releaseAll(PLAYER_ID, false, 5000L));

        assertEquals(targetSessionId, readSessionId(PLAYER_ID));
        assertEquals("server-b", readSessionOwner(PLAYER_ID));
        assertEquals(PlayerStateLoadState.STALE, handleA.loadState(PLAYER_ID));
    }

    @Test
    public void prepareTransferFlushesDirtySnapshotAndKeepsSessionForTarget() throws Exception {
        DefaultPlayerStateSyncService service = new DefaultPlayerStateSyncService(
                fakePlugin("LmCore"),
                databases,
                new TestServerIdentity("server-a"),
                redis,
                json
        );
        PlayerStateHandle<Map<String, Integer>> handle = service.register(
                fakePlugin("LmSkillView"),
                new SkillLevelsStore(),
                new PlayerStateSyncOptions("skill-upgrade-levels", false, true, 3000L)
        );

        assertEquals(PlayerStateLoadState.READY, handle.ensureLoaded(PLAYER_ID).get(5, TimeUnit.SECONDS));
        Map<String, Integer> updated = new HashMap<String, Integer>();
        updated.put("prepare-transfer", 501);
        handle.setSnapshot(PLAYER_ID, updated);
        String transferId = "00000000-0000-0000-0000-00000000aa01";

        assertTrue(service.prepareTransfer(PLAYER_ID, transferId, "server-b", System.currentTimeMillis() + 5000L, 5000L));

        assertEquals(501, readLevel("prepare-transfer"));
        assertNotNull(readSessionId(PLAYER_ID));
        assertEquals("TRANSFER_READY", readSessionLoadState(PLAYER_ID));
        assertEquals(transferId, readSessionTransferId(PLAYER_ID));
        assertEquals(PlayerStateTransferIntentStore.STATE_READY, readTransferIntentState(transferId));
        assertEquals(PlayerStateLoadState.NOT_REQUESTED, handle.loadState(PLAYER_ID));
    }

    @Test
    public void prepareTransferFailsClosedWhenDirtySaveFails() throws Exception {
        DatabaseRegistryService faultyRegistry = new SingleServiceDatabaseRegistry(
                new FaultInjectingDatabaseService(
                        new TestDatabaseService(jdbcUrl, true),
                        "INSERT INTO lmcore_player_state_revision",
                        new SQLException("simulated revision insert failure", "08006")
                )
        );
        DefaultPlayerStateSyncService service = new DefaultPlayerStateSyncService(
                fakePlugin("LmCore"),
                faultyRegistry,
                new TestServerIdentity("server-a"),
                redis,
                json
        );
        PlayerStateHandle<Map<String, Integer>> handle = service.register(
                fakePlugin("LmSkillView"),
                new SkillLevelsStore(),
                new PlayerStateSyncOptions("skill-upgrade-levels", false, true, 3000L)
        );

        assertEquals(PlayerStateLoadState.READY, handle.ensureLoaded(PLAYER_ID).get(5, TimeUnit.SECONDS));
        Map<String, Integer> updated = new HashMap<String, Integer>();
        updated.put("prepare-transfer-fail", 502);
        handle.setSnapshot(PLAYER_ID, updated);
        String transferId = "00000000-0000-0000-0000-00000000aa02";

        assertTrue(!service.prepareTransfer(PLAYER_ID, transferId, "server-b", System.currentTimeMillis() + 5000L, 5000L));

        assertEquals(-1, readLevel("prepare-transfer-fail"));
        assertEquals("READY", readSessionLoadState(PLAYER_ID));
        assertNull(readSessionTransferId(PLAYER_ID));
        assertEquals(PlayerStateTransferIntentStore.STATE_FAILED, readTransferIntentState(transferId));
        assertEquals(PlayerStateLoadState.FAILED, handle.loadState(PLAYER_ID));
    }

    @Test
    public void prepareTransferStoresProxyFencingToken() throws Exception {
        DefaultPlayerStateSyncService service = new DefaultPlayerStateSyncService(
                fakePlugin("LmCore"),
                databases,
                new TestServerIdentity("server-a"),
                redis,
                json
        );
        PlayerStateHandle<Map<String, Integer>> handle = service.register(
                fakePlugin("LmSkillView"),
                new SkillLevelsStore(),
                new PlayerStateSyncOptions("skill-upgrade-levels", false, true, 3000L)
        );

        assertEquals(PlayerStateLoadState.READY, handle.ensureLoaded(PLAYER_ID).get(5, TimeUnit.SECONDS));
        String transferId = "00000000-0000-0000-0000-00000000aa12";

        assertTrue(service.prepareTransfer(PLAYER_ID, transferId, "fence-12", "server-b", System.currentTimeMillis() + 5000L, 5000L));

        assertEquals("fence-12", readTransferFencingToken(transferId));
        assertEquals(PlayerStateTransferIntentStore.STATE_READY, readTransferIntentState(transferId));
    }

    @Test
    public void targetConsumesPreparedTransferIntentAndCommitsIt() throws Exception {
        DefaultPlayerStateSyncService serverA = new DefaultPlayerStateSyncService(
                fakePlugin("LmCoreA"),
                databases,
                new TestServerIdentity("server-a"),
                redis,
                json
        );
        DefaultPlayerStateSyncService serverB = new DefaultPlayerStateSyncService(
                fakePlugin("LmCoreB"),
                databases,
                new TestServerIdentity("server-b"),
                redis,
                json
        );
        PlayerStateSyncOptions options = new PlayerStateSyncOptions("skill-upgrade-levels", false, true, 3000L, 50L, 60000L);
        PlayerStateHandle<Map<String, Integer>> handleA = serverA.register(fakePlugin("LmSkillView"), new SkillLevelsStore(), options);
        PlayerStateHandle<Map<String, Integer>> handleB = serverB.register(fakePlugin("LmSkillView"), new SkillLevelsStore(), options);

        assertEquals(PlayerStateLoadState.READY, handleA.ensureLoaded(PLAYER_ID).get(5, TimeUnit.SECONDS));
        Map<String, Integer> updated = new HashMap<String, Integer>();
        updated.put("transfer-consume", 503);
        handleA.setSnapshot(PLAYER_ID, updated);
        String transferId = "00000000-0000-0000-0000-00000000aa03";
        assertTrue(serverA.prepareTransfer(PLAYER_ID, transferId, "server-b", System.currentTimeMillis() + 5000L, 5000L));
        String sourceSessionId = readSessionId(PLAYER_ID);
        long preparedEpoch = readLeaseEpoch(PLAYER_ID);

        assertEquals(PlayerStateLoadState.READY, handleB.ensureLoaded(PLAYER_ID).get(5, TimeUnit.SECONDS));

        assertEquals(Integer.valueOf(503), handleB.snapshot(PLAYER_ID).get("transfer-consume"));
        assertEquals("server-b", readSessionOwner(PLAYER_ID));
        assertEquals("READY", readSessionLoadState(PLAYER_ID));
        assertNull(readSessionTransferId(PLAYER_ID));
        assertTrue("target takeover should increment lease_epoch", readLeaseEpoch(PLAYER_ID) > preparedEpoch);
        assertTrue("target should use a fresh session id", !sourceSessionId.equals(readSessionId(PLAYER_ID)));
        assertEquals(PlayerStateTransferIntentStore.STATE_COMMITTED, readTransferIntentState(transferId));
    }

    @Test
    public void targetConsumesPreparedTransferForMultipleStateHandles() throws Exception {
        DefaultPlayerStateSyncService serverA = new DefaultPlayerStateSyncService(
                fakePlugin("LmCoreA"),
                databases,
                new TestServerIdentity("server-a"),
                redis,
                json
        );
        DefaultPlayerStateSyncService serverB = new DefaultPlayerStateSyncService(
                fakePlugin("LmCoreB"),
                databases,
                new TestServerIdentity("server-b"),
                redis,
                json
        );
        PlayerStateSyncOptions levelOptions = new PlayerStateSyncOptions("skill-upgrade-levels", false, true, 3000L, 50L, 60000L);
        PlayerStateSyncOptions titleOptions = new PlayerStateSyncOptions("skill-title-levels", false, true, 3000L, 50L, 60000L);
        org.bukkit.plugin.Plugin owner = fakePlugin("LmSkillView");
        PlayerStateHandle<Map<String, Integer>> levelsA = serverA.register(owner, new SkillLevelsStore(), levelOptions);
        PlayerStateHandle<Map<String, Integer>> titlesA = serverA.register(owner, new SkillTitlesStore(), titleOptions);
        PlayerStateHandle<Map<String, Integer>> levelsB = serverB.register(owner, new SkillLevelsStore(), levelOptions);
        PlayerStateHandle<Map<String, Integer>> titlesB = serverB.register(owner, new SkillTitlesStore(), titleOptions);

        assertEquals(PlayerStateLoadState.READY, levelsA.ensureLoaded(PLAYER_ID).get(5, TimeUnit.SECONDS));
        assertEquals(PlayerStateLoadState.READY, titlesA.ensureLoaded(PLAYER_ID).get(5, TimeUnit.SECONDS));
        Map<String, Integer> levelUpdate = new HashMap<String, Integer>();
        levelUpdate.put("multi-level", 601);
        levelsA.setSnapshot(PLAYER_ID, levelUpdate);
        Map<String, Integer> titleUpdate = new HashMap<String, Integer>();
        titleUpdate.put("multi-title", 602);
        titlesA.setSnapshot(PLAYER_ID, titleUpdate);
        String transferId = "00000000-0000-0000-0000-00000000aa13";

        assertTrue(serverA.prepareTransfer(PLAYER_ID, transferId, "server-b", System.currentTimeMillis() + 5000L, 5000L));

        assertEquals(PlayerStateLoadState.READY, levelsB.ensureLoaded(PLAYER_ID).get(5, TimeUnit.SECONDS));
        assertEquals(PlayerStateLoadState.READY, titlesB.ensureLoaded(PLAYER_ID).get(5, TimeUnit.SECONDS));
        assertEquals(Integer.valueOf(601), levelsB.snapshot(PLAYER_ID).get("multi-level"));
        assertEquals(Integer.valueOf(602), titlesB.snapshot(PLAYER_ID).get("multi-title"));
        assertEquals(2, countTransferIntentState(transferId, PlayerStateTransferIntentStore.STATE_COMMITTED));
    }

    @Test
    public void wrongTargetCannotConsumePreparedTransferIntent() throws Exception {
        DefaultPlayerStateSyncService serverA = new DefaultPlayerStateSyncService(
                fakePlugin("LmCoreA"),
                databases,
                new TestServerIdentity("server-a"),
                redis,
                json
        );
        DefaultPlayerStateSyncService serverC = new DefaultPlayerStateSyncService(
                fakePlugin("LmCoreC"),
                databases,
                new TestServerIdentity("server-c"),
                redis,
                json
        );
        DefaultPlayerStateSyncService serverB = new DefaultPlayerStateSyncService(
                fakePlugin("LmCoreB"),
                databases,
                new TestServerIdentity("server-b"),
                redis,
                json
        );
        PlayerStateSyncOptions options = new PlayerStateSyncOptions("skill-upgrade-levels", false, true, 3000L);
        PlayerStateHandle<Map<String, Integer>> handleA = serverA.register(fakePlugin("LmSkillView"), new SkillLevelsStore(), options);
        PlayerStateHandle<Map<String, Integer>> handleC = serverC.register(fakePlugin("LmSkillView"), new SkillLevelsStore(), options);
        PlayerStateHandle<Map<String, Integer>> handleB = serverB.register(fakePlugin("LmSkillView"), new SkillLevelsStore(), options);

        assertEquals(PlayerStateLoadState.READY, handleA.ensureLoaded(PLAYER_ID).get(5, TimeUnit.SECONDS));
        String transferId = "00000000-0000-0000-0000-00000000aa04";
        assertTrue(serverA.prepareTransfer(PLAYER_ID, transferId, "server-b", System.currentTimeMillis() + 5000L, 5000L));
        long startedAt = System.nanoTime();

        assertEquals(PlayerStateLoadState.FAILED, handleC.ensureLoaded(PLAYER_ID).get(1, TimeUnit.SECONDS));

        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);
        assertTrue("wrong target should fail without waiting for handoff timeout", elapsedMillis < 500L);
        assertEquals("server-a", readSessionOwner(PLAYER_ID));
        assertEquals("TRANSFER_READY", readSessionLoadState(PLAYER_ID));
        assertEquals(transferId, readSessionTransferId(PLAYER_ID));
        assertEquals(PlayerStateTransferIntentStore.STATE_READY, readTransferIntentState(transferId));

        assertEquals(PlayerStateLoadState.READY, handleB.ensureLoaded(PLAYER_ID).get(5, TimeUnit.SECONDS));
        assertEquals("server-b", readSessionOwner(PLAYER_ID));
        assertEquals(PlayerStateTransferIntentStore.STATE_COMMITTED, readTransferIntentState(transferId));
    }

    @Test
    public void targetDoesNotConsumeExpiredPreparedTransferIntent() throws Exception {
        DefaultPlayerStateSyncService serverA = new DefaultPlayerStateSyncService(
                fakePlugin("LmCoreA"),
                databases,
                new TestServerIdentity("server-a"),
                redis,
                json
        );
        DefaultPlayerStateSyncService serverB = new DefaultPlayerStateSyncService(
                fakePlugin("LmCoreB"),
                databases,
                new TestServerIdentity("server-b"),
                redis,
                json
        );
        PlayerStateSyncOptions options = new PlayerStateSyncOptions("skill-upgrade-levels", false, true, 3000L);
        PlayerStateHandle<Map<String, Integer>> handleA = serverA.register(fakePlugin("LmSkillView"), new SkillLevelsStore(), options);
        PlayerStateHandle<Map<String, Integer>> handleB = serverB.register(fakePlugin("LmSkillView"), new SkillLevelsStore(), options);

        assertEquals(PlayerStateLoadState.READY, handleA.ensureLoaded(PLAYER_ID).get(5, TimeUnit.SECONDS));
        String transferId = "00000000-0000-0000-0000-00000000aa05";
        assertTrue(serverA.prepareTransfer(PLAYER_ID, transferId, "server-b", System.currentTimeMillis() - 1L, 5000L));

        assertEquals(PlayerStateLoadState.FAILED, handleB.ensureLoaded(PLAYER_ID).get(1, TimeUnit.SECONDS));

        assertEquals("server-a", readSessionOwner(PLAYER_ID));
        assertEquals("TRANSFER_READY", readSessionLoadState(PLAYER_ID));
        assertEquals(transferId, readSessionTransferId(PLAYER_ID));
        assertEquals(PlayerStateTransferIntentStore.STATE_EXPIRED, readTransferIntentState(transferId));
    }

    @Test
    public void slowPlayerLoadDoesNotBlockUnrelatedPlayer() throws Exception {
        CountDownLatch firstLoadStarted = new CountDownLatch(1);
        CountDownLatch releaseFirstLoad = new CountDownLatch(1);
        UUID secondPlayer = UUID.fromString("00000000-0000-0000-0000-000000000125");
        DefaultPlayerStateSyncService service = new DefaultPlayerStateSyncService(
                fakePlugin("LmCore"),
                databases,
                new TestServerIdentity("server-a"),
                redis,
                json
        );
        PlayerStateHandle<Map<String, Integer>> handle = service.register(
                fakePlugin("LmSkillView"),
                new BlockingOnePlayerSkillLevelsStore(PLAYER_ID, firstLoadStarted, releaseFirstLoad),
                new PlayerStateSyncOptions("skill-upgrade-levels", false, true, 3000L)
        );

        java.util.concurrent.CompletableFuture<PlayerStateLoadState> blockedLoad = handle.ensureLoaded(PLAYER_ID);
        assertTrue(firstLoadStarted.await(5, TimeUnit.SECONDS));

        assertEquals(PlayerStateLoadState.READY, handle.ensureLoaded(secondPlayer).get(1, TimeUnit.SECONDS));

        releaseFirstLoad.countDown();
        assertEquals(PlayerStateLoadState.READY, blockedLoad.get(5, TimeUnit.SECONDS));
    }

    @Test
    public void playerStateStatementsUseConfiguredQueryTimeout() throws Exception {
        QueryTimeoutRecordingDatabaseService recordingDatabase =
                new QueryTimeoutRecordingDatabaseService(new TestDatabaseService(jdbcUrl, true));
        DefaultPlayerStateSyncService service = new DefaultPlayerStateSyncService(
                fakePlugin("LmCore"),
                new SingleServiceDatabaseRegistry(recordingDatabase),
                new TestServerIdentity("server-a"),
                redis,
                json
        );
        YamlConfiguration config = new YamlConfiguration();
        config.set("player-state.worker-threads", 2);
        config.set("player-state.sql-query-timeout-seconds", 2);
        service.reload(config);
        PlayerStateHandle<Map<String, Integer>> handle = service.register(
                fakePlugin("LmSkillView"),
                new SkillLevelsStore(),
                new PlayerStateSyncOptions("skill-upgrade-levels", false, true, 3000L)
        );

        assertEquals(PlayerStateLoadState.READY, handle.ensureLoaded(PLAYER_ID).get(5, TimeUnit.SECONDS));

        assertTrue(recordingDatabase.queryTimeouts().contains(2));
        assertTrue(service.statusMessage().contains("worker-threads=2"));
        assertTrue(service.statusMessage().contains("sql-timeout-seconds=2"));
    }

    @Test
    public void coordinatorTablesAreInitializedOncePerDatabaseForMultipleHandles() throws Exception {
        CountingCoordinatorSchemaDatabaseService countingDatabase =
                new CountingCoordinatorSchemaDatabaseService(new TestDatabaseService(jdbcUrl, true));
        DefaultPlayerStateSyncService service = new DefaultPlayerStateSyncService(
                fakePlugin("LmCore"),
                new SingleServiceDatabaseRegistry(countingDatabase),
                new TestServerIdentity("server-a"),
                redis,
                json
        );
        org.bukkit.plugin.Plugin owner = fakePlugin("LmSkillView");
        PlayerStateHandle<Map<String, Integer>> levels = service.register(
                owner,
                new SkillLevelsStore(),
                new PlayerStateSyncOptions("skill-upgrade-levels", false, true, 3000L)
        );
        PlayerStateHandle<Map<String, Integer>> titles = service.register(
                owner,
                new SkillTitlesStore(),
                new PlayerStateSyncOptions("skill-title-levels", false, true, 3000L)
        );

        assertEquals(PlayerStateLoadState.READY, levels.ensureLoaded(PLAYER_ID).get(5, TimeUnit.SECONDS));
        assertEquals(PlayerStateLoadState.READY, titles.ensureLoaded(PLAYER_ID).get(5, TimeUnit.SECONDS));

        assertEquals(1, countingDatabase.sessionTableCreateCount());
    }

    @Test
    public void transferReaperExpiresOpenIntentsAndUpdatesStatus() throws Exception {
        DefaultPlayerStateSyncService service = new DefaultPlayerStateSyncService(
                fakePlugin("LmCore"),
                databases,
                new TestServerIdentity("server-a"),
                redis,
                json
        );
        service.register(
                fakePlugin("LmSkillView"),
                new SkillLevelsStore(),
                new PlayerStateSyncOptions("skill-upgrade-levels", false, true, 3000L)
        );
        String expiredTransferId = "00000000-0000-0000-0000-00000000aa21";
        String readyTransferId = "00000000-0000-0000-0000-00000000aa22";
        try (Connection connection = DriverManager.getConnection(jdbcUrl)) {
            PlayerStateTransferIntentStore.create(connection, new PlayerStateTransferIntent(
                    "LmSkillView",
                    "skill-upgrade-levels",
                    expiredTransferId,
                    PLAYER_ID,
                    "server-a",
                    "server-b",
                    PlayerStateTransferIntentStore.STATE_REQUESTED,
                    "token-expired",
                    100L,
                    200L,
                    null,
                    null,
                    null
            ));
            PlayerStateTransferIntentStore.create(connection, new PlayerStateTransferIntent(
                    "LmSkillView",
                    "skill-upgrade-levels",
                    readyTransferId,
                    PLAYER_ID,
                    "server-a",
                    "server-b",
                    PlayerStateTransferIntentStore.STATE_READY,
                    "token-ready",
                    100L,
                    System.currentTimeMillis() + 60_000L,
                    150L,
                    null,
                    null
            ));
        }

        assertEquals(1, service.runTransferReaper());

        assertEquals(PlayerStateTransferIntentStore.STATE_EXPIRED, readTransferIntentState(expiredTransferId));
        assertEquals(PlayerStateTransferIntentStore.STATE_READY, readTransferIntentState(readyTransferId));
        String status = service.statusLines().toString();
        assertTrue(status.contains("Transfer intents: REQUESTED=0, READY=1, COMMITTED=0, FAILED=0, EXPIRED=1"));
        assertTrue(status.contains("last-expired=1"));
    }

    @Test
    public void playerStatusLinesIncludeLocalAndDatabaseSession() throws Exception {
        DefaultPlayerStateSyncService service = new DefaultPlayerStateSyncService(
                fakePlugin("LmCore"),
                databases,
                new TestServerIdentity("server-a"),
                redis,
                json
        );
        PlayerStateHandle<Map<String, Integer>> handle = service.register(
                fakePlugin("LmSkillView"),
                new SkillLevelsStore(),
                new PlayerStateSyncOptions("skill-upgrade-levels", false, true, 3000L)
        );

        assertEquals(PlayerStateLoadState.READY, handle.ensureLoaded(PLAYER_ID).get(5, TimeUnit.SECONDS));
        Map<String, Integer> dirtySnapshot = new HashMap<String, Integer>();
        dirtySnapshot.put("diagnostics", 9);
        handle.setSnapshot(PLAYER_ID, dirtySnapshot);

        String lines = service.playerStatusLines(PLAYER_ID).toString();

        assertTrue(lines.contains("LmSkillView/skill-upgrade-levels"));
        assertTrue(lines.contains("local=READY"));
        assertTrue(lines.contains("dirty=true"));
        assertTrue(lines.contains("db-owner=server-a"));
        assertTrue(lines.contains("db-state=READY"));
        assertTrue(lines.contains("db-epoch="));
    }

    @Test
    public void playerTransferLinesListRecentTransferIntents() throws Exception {
        DefaultPlayerStateSyncService service = new DefaultPlayerStateSyncService(
                fakePlugin("LmCore"),
                databases,
                new TestServerIdentity("server-a"),
                redis,
                json
        );
        service.register(
                fakePlugin("LmSkillView"),
                new SkillLevelsStore(),
                new PlayerStateSyncOptions("skill-upgrade-levels", false, true, 3000L)
        );
        String transferId = "00000000-0000-0000-0000-00000000aa31";
        try (Connection connection = DriverManager.getConnection(jdbcUrl)) {
            PlayerStateTransferIntentStore.create(connection, new PlayerStateTransferIntent(
                    "LmSkillView",
                    "skill-upgrade-levels",
                    transferId,
                    PLAYER_ID,
                    "server-a",
                    "server-b",
                    PlayerStateTransferIntentStore.STATE_READY,
                    "token-diagnostics",
                    100L,
                    System.currentTimeMillis() + 60_000L,
                    150L,
                    null,
                    null
            ));
        }

        String lines = service.playerTransferLines(PLAYER_ID, 5).toString();

        assertTrue(lines.contains("plugin=LmSkillView"));
        assertTrue(lines.contains("state-key=skill-upgrade-levels"));
        assertTrue(lines.contains("transfer=" + transferId));
        assertTrue(lines.contains("target=server-b"));
        assertTrue(lines.contains("state=READY"));
    }

    @Test
    public void statusLinesWarnWhenSqlTimeoutDisabledAndOpenTransferIsOld() throws Exception {
        DefaultPlayerStateSyncService service = new DefaultPlayerStateSyncService(
                fakePlugin("LmCore"),
                databases,
                new TestServerIdentity("server-a"),
                redis,
                json
        );
        YamlConfiguration config = new YamlConfiguration();
        config.set("player-state.sql-query-timeout-seconds", 0);
        service.reload(config);
        service.register(
                fakePlugin("LmSkillView"),
                new SkillLevelsStore(),
                new PlayerStateSyncOptions("skill-upgrade-levels", false, true, 3000L)
        );
        try (Connection connection = DriverManager.getConnection(jdbcUrl)) {
            PlayerStateTransferIntentStore.create(connection, new PlayerStateTransferIntent(
                    "LmSkillView",
                    "skill-upgrade-levels",
                    "00000000-0000-0000-0000-00000000aa32",
                    PLAYER_ID,
                    "server-a",
                    "server-b",
                    PlayerStateTransferIntentStore.STATE_READY,
                    "token-risk",
                    System.currentTimeMillis() - 120_000L,
                    System.currentTimeMillis() + 60_000L,
                    System.currentTimeMillis() - 110_000L,
                    null,
                    null
            ));
        }

        service.runTransferReaper();
        String status = service.statusLines().toString();

        assertTrue(status.contains("风险提示:"));
        assertTrue(status.contains("SQL_TIMEOUT_DISABLED"));
        assertTrue(status.contains("OPEN_TRANSFER_OLDEST_MS="));
    }

    @Test
    public void heartbeatRefreshKeepsActiveSessionFromBeingTreatedAsExpired() throws Exception {
        DefaultPlayerStateSyncService serverA = new DefaultPlayerStateSyncService(
                fakePlugin("LmCoreA"),
                databases,
                new TestServerIdentity("server-a"),
                redis,
                json
        );
        DefaultPlayerStateSyncService serverB = new DefaultPlayerStateSyncService(
                fakePlugin("LmCoreB"),
                databases,
                new TestServerIdentity("server-b"),
                redis,
                json
        );
        PlayerStateSyncOptions options = new PlayerStateSyncOptions("skill-upgrade-levels", true, true, 3000L, 3000L, 500L);
        PlayerStateHandle<Map<String, Integer>> handleA = serverA.register(fakePlugin("LmSkillView"), new SkillLevelsStore(), options);
        PlayerStateHandle<Map<String, Integer>> handleB = serverB.register(fakePlugin("LmSkillView"), new SkillLevelsStore(), options);

        assertEquals(PlayerStateLoadState.READY, handleA.ensureLoaded(PLAYER_ID).get(5, TimeUnit.SECONDS));
        backdateSessionTouchedAt(PLAYER_ID, System.currentTimeMillis() - 10_000L);
        serverA.heartbeatAllSessions();

        Map<String, Integer> updated = new HashMap<String, Integer>();
        updated.put("zeta", 34);
        handleA.setSnapshot(PLAYER_ID, updated);

        assertEquals(PlayerStateLoadState.READY, handleB.ensureLoaded(PLAYER_ID).get(5, TimeUnit.SECONDS));
        assertEquals(34, readLevel("zeta"));
        assertEquals(34, handleB.snapshot(PLAYER_ID).get("zeta").intValue());
    }

    @Test
    public void oldSourceHeartbeatAfterTakeoverMarksEntryStale() throws Exception {
        DefaultPlayerStateSyncService serverA = new DefaultPlayerStateSyncService(
                fakePlugin("LmCoreA"),
                databases,
                new TestServerIdentity("server-a"),
                redis,
                json
        );
        DefaultPlayerStateSyncService serverB = new DefaultPlayerStateSyncService(
                fakePlugin("LmCoreB"),
                databases,
                new TestServerIdentity("server-b"),
                redis,
                json
        );
        PlayerStateSyncOptions options = new PlayerStateSyncOptions("skill-upgrade-levels", false, true, 3000L, 10L, 500L);
        PlayerStateHandle<Map<String, Integer>> handleA = serverA.register(fakePlugin("LmSkillView"), new SkillLevelsStore(), options);
        PlayerStateHandle<Map<String, Integer>> handleB = serverB.register(fakePlugin("LmSkillView"), new SkillLevelsStore(), options);

        assertEquals(PlayerStateLoadState.READY, handleA.ensureLoaded(PLAYER_ID).get(5, TimeUnit.SECONDS));
        backdateSessionTouchedAt(PLAYER_ID, System.currentTimeMillis() - 10_000L);
        assertEquals(PlayerStateLoadState.READY, handleB.ensureLoaded(PLAYER_ID).get(5, TimeUnit.SECONDS));

        serverA.heartbeatAllSessions();

        waitForLoadState(handleA, PLAYER_ID, PlayerStateLoadState.STALE);
        assertEquals("server-b", readSessionOwner(PLAYER_ID));
    }

    @Test
    public void remoteLoadFailsWhenActiveOwnerDoesNotAcknowledgeHandoff() throws Exception {
        DefaultPlayerStateSyncService serverA = new DefaultPlayerStateSyncService(
                fakePlugin("LmCoreA"),
                databases,
                new TestServerIdentity("server-a"),
                new FakeRedisEventService(),
                json
        );
        DefaultPlayerStateSyncService serverB = new DefaultPlayerStateSyncService(
                fakePlugin("LmCoreB"),
                databases,
                new TestServerIdentity("server-b"),
                new FakeRedisEventService(),
                json
        );
        PlayerStateSyncOptions options = new PlayerStateSyncOptions("skill-upgrade-levels", true, true, 3000L, 200L, 5000L);
        PlayerStateHandle<Map<String, Integer>> handleA = serverA.register(fakePlugin("LmSkillView"), new SkillLevelsStore(), options);
        PlayerStateHandle<Map<String, Integer>> handleB = serverB.register(fakePlugin("LmSkillView"), new SkillLevelsStore(), options);

        assertEquals(PlayerStateLoadState.READY, handleA.ensureLoaded(PLAYER_ID).get(5, TimeUnit.SECONDS));

        assertEquals(PlayerStateLoadState.FAILED, handleB.ensureLoaded(PLAYER_ID).get(5, TimeUnit.SECONDS));
        assertEquals(PlayerStateLoadState.READY, handleA.loadState(PLAYER_ID));
    }

    @Test
    public void remoteLoadCanTakeOverAfterLeaseExpiresWithoutHandoffAck() throws Exception {
        DefaultPlayerStateSyncService serverA = new DefaultPlayerStateSyncService(
                fakePlugin("LmCoreA"),
                databases,
                new TestServerIdentity("server-a"),
                new FakeRedisEventService(),
                json
        );
        DefaultPlayerStateSyncService serverB = new DefaultPlayerStateSyncService(
                fakePlugin("LmCoreB"),
                databases,
                new TestServerIdentity("server-b"),
                new FakeRedisEventService(),
                json
        );
        PlayerStateSyncOptions options = new PlayerStateSyncOptions("skill-upgrade-levels", true, true, 3000L, 200L, 100L);
        PlayerStateHandle<Map<String, Integer>> handleA = serverA.register(fakePlugin("LmSkillView"), new SkillLevelsStore(), options);
        PlayerStateHandle<Map<String, Integer>> handleB = serverB.register(fakePlugin("LmSkillView"), new SkillLevelsStore(), options);

        assertEquals(PlayerStateLoadState.READY, handleA.ensureLoaded(PLAYER_ID).get(5, TimeUnit.SECONDS));
        backdateSessionTouchedAt(PLAYER_ID, System.currentTimeMillis() - 10_000L);

        assertEquals(PlayerStateLoadState.READY, handleB.ensureLoaded(PLAYER_ID).get(5, TimeUnit.SECONDS));
        assertEquals(PlayerStateSaveResult.NO_CHANGES, handleA.save(PLAYER_ID).get(5, TimeUnit.SECONDS));
        Map<String, Integer> oldUpdate = new HashMap<String, Integer>();
        oldUpdate.put("eta", 55);
        handleA.setSnapshot(PLAYER_ID, oldUpdate);
        assertEquals(PlayerStateSaveResult.STALE_SESSION, handleA.save(PLAYER_ID).get(5, TimeUnit.SECONDS));
        assertEquals(PlayerStateLoadState.STALE, handleA.loadState(PLAYER_ID));
    }

    @Test
    public void oldSourceSaveAfterTakeoverReturnsStaleSession() throws Exception {
        DefaultPlayerStateSyncService serverA = new DefaultPlayerStateSyncService(
                fakePlugin("LmCoreA"),
                databases,
                new TestServerIdentity("server-a"),
                redis,
                json
        );
        DefaultPlayerStateSyncService serverB = new DefaultPlayerStateSyncService(
                fakePlugin("LmCoreB"),
                databases,
                new TestServerIdentity("server-b"),
                redis,
                json
        );
        PlayerStateSyncOptions options = new PlayerStateSyncOptions("skill-upgrade-levels", false, true, 3000L, 10L, 500L);
        PlayerStateHandle<Map<String, Integer>> handleA = serverA.register(fakePlugin("LmSkillView"), new SkillLevelsStore(), options);
        PlayerStateHandle<Map<String, Integer>> handleB = serverB.register(fakePlugin("LmSkillView"), new SkillLevelsStore(), options);

        assertEquals(PlayerStateLoadState.READY, handleA.ensureLoaded(PLAYER_ID).get(5, TimeUnit.SECONDS));
        backdateSessionTouchedAt(PLAYER_ID, System.currentTimeMillis() - 10_000L);
        assertEquals(PlayerStateLoadState.READY, handleB.ensureLoaded(PLAYER_ID).get(5, TimeUnit.SECONDS));

        Map<String, Integer> oldUpdate = new HashMap<String, Integer>();
        oldUpdate.put("epoch-stale-save", 301);
        handleA.setSnapshot(PLAYER_ID, oldUpdate);

        assertEquals(PlayerStateSaveResult.STALE_SESSION, handleA.save(PLAYER_ID).get(5, TimeUnit.SECONDS));
        assertEquals(PlayerStateLoadState.STALE, handleA.loadState(PLAYER_ID));
        assertEquals(-1, readLevel("epoch-stale-save"));
    }

    @Test
    public void loadBecomesStaleWhenReadyTouchLosesOwnership() throws Exception {
        DatabaseRegistryService faultyRegistry = new SingleServiceDatabaseRegistry(
                new ZeroUpdateDatabaseService(
                        new TestDatabaseService(jdbcUrl, true),
                        "UPDATE lmcore_player_state_session SET load_state = ?"
                )
        );
        DefaultPlayerStateSyncService service = new DefaultPlayerStateSyncService(
                fakePlugin("LmCore"),
                faultyRegistry,
                new TestServerIdentity("server-a"),
                redis,
                json
        );
        PlayerStateHandle<Map<String, Integer>> handle = service.register(
                fakePlugin("LmSkillView"),
                new SkillLevelsStore(),
                new PlayerStateSyncOptions("skill-upgrade-levels", false, true, 3000L)
        );

        assertEquals(PlayerStateLoadState.STALE, handle.ensureLoaded(PLAYER_ID).get(5, TimeUnit.SECONDS));
        assertEquals(PlayerStateLoadState.STALE, handle.loadState(PLAYER_ID));
    }

    @Test
    public void nonDuplicateSessionInsertFailureDoesNotBecomeReady() throws Exception {
        DatabaseRegistryService faultyRegistry = new SingleServiceDatabaseRegistry(
                new FaultInjectingDatabaseService(
                        new TestDatabaseService(jdbcUrl, true),
                        "INSERT INTO lmcore_player_state_session",
                        new SQLException("simulated session insert failure", "08006")
                )
        );
        DefaultPlayerStateSyncService service = new DefaultPlayerStateSyncService(
                fakePlugin("LmCore"),
                faultyRegistry,
                new TestServerIdentity("server-a"),
                redis,
                json
        );
        PlayerStateHandle<Map<String, Integer>> handle = service.register(
                fakePlugin("LmSkillView"),
                new SkillLevelsStore(),
                new PlayerStateSyncOptions("skill-upgrade-levels", false, true, 3000L)
        );

        ExecutionException exception = assertThrows(
                ExecutionException.class,
                () -> handle.ensureLoaded(PLAYER_ID).get(5, TimeUnit.SECONDS)
        );
        assertTrue(rootMessage(exception).contains("session insert failure"));
        assertEquals(PlayerStateLoadState.FAILED, handle.loadState(PLAYER_ID));
    }

    @Test
    public void nonDuplicateRevisionInsertFailureRollsBackBusinessWrite() throws Exception {
        DatabaseRegistryService faultyRegistry = new SingleServiceDatabaseRegistry(
                new FaultInjectingDatabaseService(
                        new TestDatabaseService(jdbcUrl, true),
                        "INSERT INTO lmcore_player_state_revision",
                        new SQLException("simulated revision insert failure", "08006")
                )
        );
        DefaultPlayerStateSyncService service = new DefaultPlayerStateSyncService(
                fakePlugin("LmCore"),
                faultyRegistry,
                new TestServerIdentity("server-a"),
                redis,
                json
        );
        PlayerStateHandle<Map<String, Integer>> handle = service.register(
                fakePlugin("LmSkillView"),
                new SkillLevelsStore(),
                new PlayerStateSyncOptions("skill-upgrade-levels", false, true, 3000L)
        );

        assertEquals(PlayerStateLoadState.READY, handle.ensureLoaded(PLAYER_ID).get(5, TimeUnit.SECONDS));
        Map<String, Integer> update = new HashMap<String, Integer>();
        update.put("gamma", 11);
        handle.setSnapshot(PLAYER_ID, update);

        assertEquals(PlayerStateSaveResult.FAILED, handle.save(PLAYER_ID).get(5, TimeUnit.SECONDS));
        assertEquals(-1, readLevel("gamma"));
        assertEquals(PlayerStateLoadState.FAILED, handle.loadState(PLAYER_ID));
    }

    @Test
    public void coordinatorTablesAreRecreatedAfterDatabaseSwitch() throws Exception {
        String secondJdbcUrl = "jdbc:h2:mem:playerstate-" + System.nanoTime() + ";MODE=MySQL;DB_CLOSE_DELAY=-1";
        initializeSkillLevelTable(secondJdbcUrl);
        SwitchableDatabaseRegistry switchable = new SwitchableDatabaseRegistry(jdbcUrl, secondJdbcUrl);
        DefaultPlayerStateSyncService service = new DefaultPlayerStateSyncService(
                fakePlugin("LmCore"),
                switchable,
                new TestServerIdentity("server-a"),
                redis,
                json
        );
        PlayerStateHandle<Map<String, Integer>> handle = service.register(
                fakePlugin("LmSkillView"),
                new SkillLevelsStore(),
                new PlayerStateSyncOptions("skill-upgrade-levels", false, true, 3000L)
        );

        assertEquals(PlayerStateLoadState.READY, handle.ensureLoaded(PLAYER_ID).get(5, TimeUnit.SECONDS));
        switchable.useSecondary();

        UUID secondPlayer = UUID.fromString("00000000-0000-0000-0000-000000000124");
        assertEquals(PlayerStateLoadState.READY, handle.ensureLoaded(secondPlayer).get(5, TimeUnit.SECONDS));
    }

    @Test
    public void coordinatorSessionTableIncludesLeaseEpoch() throws Exception {
        DefaultPlayerStateSyncService service = new DefaultPlayerStateSyncService(
                fakePlugin("LmCore"),
                databases,
                new TestServerIdentity("server-a"),
                redis,
                json
        );
        PlayerStateHandle<Map<String, Integer>> handle = service.register(
                fakePlugin("LmSkillView"),
                new SkillLevelsStore(),
                new PlayerStateSyncOptions("skill-upgrade-levels", false, true, 3000L)
        );

        assertEquals(PlayerStateLoadState.READY, handle.ensureLoaded(PLAYER_ID).get(5, TimeUnit.SECONDS));

        assertTrue("new session should start with a positive lease epoch", readLeaseEpoch(PLAYER_ID) > 0L);
    }

    @Test
    public void oldCoordinatorSessionTableIsMigratedWithLeaseEpoch() throws Exception {
        String oldJdbcUrl = "jdbc:h2:mem:playerstate-old-" + System.nanoTime() + ";MODE=MySQL;DB_CLOSE_DELAY=-1";
        initializeSkillLevelTable(oldJdbcUrl);
        try (Connection conn = DriverManager.getConnection(oldJdbcUrl);
             Statement statement = conn.createStatement()) {
            statement.execute("CREATE TABLE lmcore_player_state_session (" +
                    "plugin_key VARCHAR(64) NOT NULL," +
                    "state_key VARCHAR(64) NOT NULL," +
                    "player_uuid VARCHAR(36) NOT NULL," +
                    "session_id VARCHAR(36) NOT NULL," +
                    "owner_server_id VARCHAR(64) NOT NULL," +
                    "load_state VARCHAR(16) NOT NULL," +
                    "acquired_at BIGINT NOT NULL," +
                    "touched_at BIGINT NOT NULL," +
                    "PRIMARY KEY (plugin_key, state_key, player_uuid))");
        }
        DatabaseRegistryService oldRegistry = new SingleServiceDatabaseRegistry(new TestDatabaseService(oldJdbcUrl, true));
        DefaultPlayerStateSyncService service = new DefaultPlayerStateSyncService(
                fakePlugin("LmCore"),
                oldRegistry,
                new TestServerIdentity("server-a"),
                redis,
                json
        );
        PlayerStateHandle<Map<String, Integer>> handle = service.register(
                fakePlugin("LmSkillView"),
                new SkillLevelsStore(),
                new PlayerStateSyncOptions("skill-upgrade-levels", false, true, 3000L)
        );

        assertEquals(PlayerStateLoadState.READY, handle.ensureLoaded(PLAYER_ID).get(5, TimeUnit.SECONDS));
    }

    @Test
    public void schemaAutoMigrateDisabledFailsFastOnOldCoordinatorTable() throws Exception {
        String oldJdbcUrl = "jdbc:h2:mem:playerstate-no-migrate-" + System.nanoTime() + ";MODE=MySQL;DB_CLOSE_DELAY=-1";
        initializeSkillLevelTable(oldJdbcUrl);
        try (Connection conn = DriverManager.getConnection(oldJdbcUrl);
             Statement statement = conn.createStatement()) {
            statement.execute("CREATE TABLE lmcore_player_state_session (" +
                    "plugin_key VARCHAR(64) NOT NULL," +
                    "state_key VARCHAR(64) NOT NULL," +
                    "player_uuid VARCHAR(36) NOT NULL," +
                    "session_id VARCHAR(36) NOT NULL," +
                    "owner_server_id VARCHAR(64) NOT NULL," +
                    "load_state VARCHAR(16) NOT NULL," +
                    "acquired_at BIGINT NOT NULL," +
                    "touched_at BIGINT NOT NULL," +
                    "PRIMARY KEY (plugin_key, state_key, player_uuid))");
        }
        DatabaseRegistryService oldRegistry = new SingleServiceDatabaseRegistry(new TestDatabaseService(oldJdbcUrl, true));
        DefaultPlayerStateSyncService service = new DefaultPlayerStateSyncService(
                fakePlugin("LmCore"),
                oldRegistry,
                new TestServerIdentity("server-a"),
                redis,
                json
        );
        YamlConfiguration config = new YamlConfiguration();
        config.set("player-state.schema-auto-migrate", false);
        service.reload(config);

        IllegalStateException exception = assertThrows(
                IllegalStateException.class,
                () -> service.register(
                        fakePlugin("LmSkillView"),
                        new SkillLevelsStore(),
                        new PlayerStateSyncOptions("skill-upgrade-levels", false, true, 3000L)
                )
        );
        assertTrue(rootMessage(exception).contains("schema-auto-migrate=false"));
        assertTrue(rootMessage(exception).contains("lease_epoch"));
        assertTrue("schema check must not add missing columns when auto-migrate is disabled",
                !columnExists(oldJdbcUrl, "lmcore_player_state_session", "lease_epoch"));
    }

    @Test
    public void schemaLinesReportCoordinatorSchemaWithoutMutating() throws Exception {
        String oldJdbcUrl = "jdbc:h2:mem:playerstate-schema-lines-" + System.nanoTime() + ";MODE=MySQL;DB_CLOSE_DELAY=-1";
        initializeSkillLevelTable(oldJdbcUrl);
        try (Connection conn = DriverManager.getConnection(oldJdbcUrl);
             Statement statement = conn.createStatement()) {
            statement.execute("CREATE TABLE lmcore_player_state_session (" +
                    "plugin_key VARCHAR(64) NOT NULL," +
                    "state_key VARCHAR(64) NOT NULL," +
                    "player_uuid VARCHAR(36) NOT NULL," +
                    "session_id VARCHAR(36) NOT NULL," +
                    "owner_server_id VARCHAR(64) NOT NULL," +
                    "load_state VARCHAR(16) NOT NULL," +
                    "acquired_at BIGINT NOT NULL," +
                    "touched_at BIGINT NOT NULL," +
                    "PRIMARY KEY (plugin_key, state_key, player_uuid))");
        }
        DatabaseRegistryService oldRegistry = new SingleServiceDatabaseRegistry(new TestDatabaseService(oldJdbcUrl, true));
        DefaultPlayerStateSyncService service = new DefaultPlayerStateSyncService(
                fakePlugin("LmCore"),
                oldRegistry,
                new TestServerIdentity("server-a"),
                redis,
                json
        );
        YamlConfiguration config = new YamlConfiguration();
        config.set("player-state.schema-auto-migrate", false);
        service.reload(config);

        String lines = service.schemaLines().toString();

        assertTrue(lines.contains("auto-migrate=false"));
        assertTrue(lines.contains("lmcore_player_state_session"));
        assertTrue(lines.contains("lease_epoch"));
        assertTrue(lines.contains("lmcore_player_state_transfer: missing"));
        assertTrue(lines.contains("result=INVALID"));
        assertTrue(!columnExists(oldJdbcUrl, "lmcore_player_state_session", "lease_epoch"));
    }

    @Test
    public void coordinatorCreatesTransferIntentTable() throws Exception {
        DefaultPlayerStateSyncService service = new DefaultPlayerStateSyncService(
                fakePlugin("LmCore"),
                databases,
                new TestServerIdentity("server-a"),
                redis,
                json
        );
        PlayerStateHandle<Map<String, Integer>> handle = service.register(
                fakePlugin("LmSkillView"),
                new SkillLevelsStore(),
                new PlayerStateSyncOptions("skill-upgrade-levels", false, true, 3000L)
        );

        assertEquals(PlayerStateLoadState.READY, handle.ensureLoaded(PLAYER_ID).get(5, TimeUnit.SECONDS));

        try (Connection connection = DriverManager.getConnection(jdbcUrl);
             Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery("SELECT COUNT(*) FROM lmcore_player_state_transfer")) {
            assertTrue(resultSet.next());
            assertEquals(0L, resultSet.getLong(1));
        }
    }

    @Test
    public void flushFailsFastOnPrimaryThreadWhenWorkIsPending() throws Exception {
        CountDownLatch loadStarted = new CountDownLatch(1);
        CountDownLatch releaseLoad = new CountDownLatch(1);
        DefaultPlayerStateSyncService service = new DefaultPlayerStateSyncService(
                fakePlugin("LmCore"),
                databases,
                new TestServerIdentity("server-a"),
                redis,
                json,
                new BooleanSupplier() {
                    @Override
                    public boolean getAsBoolean() {
                        return true;
                    }
                }
        );
        PlayerStateHandle<Map<String, Integer>> handle = service.register(
                fakePlugin("LmSkillView"),
                new BlockingSkillLevelsStore(loadStarted, releaseLoad),
                new PlayerStateSyncOptions("skill-upgrade-levels", false, true, 3000L)
        );

        java.util.concurrent.CompletableFuture<PlayerStateLoadState> pendingLoad = handle.ensureLoaded(PLAYER_ID);
        assertTrue(loadStarted.await(5, TimeUnit.SECONDS));
        Thread releaser = new Thread(() -> {
            try {
                Thread.sleep(200L);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            releaseLoad.countDown();
        });
        releaser.setDaemon(true);
        releaser.start();

        long startedAt = System.nanoTime();
        assertTrue(!handle.flush(PLAYER_ID, 5000L));
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);

        assertTrue("flush should fail fast on primary thread, elapsed=" + elapsedMillis, elapsedMillis < 150L);
        pendingLoad.get(5, TimeUnit.SECONDS);
    }

    @Test
    public void flushAllFailsFastOnPrimaryThreadWhenWorkIsPending() throws Exception {
        CountDownLatch loadStarted = new CountDownLatch(1);
        CountDownLatch releaseLoad = new CountDownLatch(1);
        DefaultPlayerStateSyncService service = new DefaultPlayerStateSyncService(
                fakePlugin("LmCore"),
                databases,
                new TestServerIdentity("server-a"),
                redis,
                json,
                new BooleanSupplier() {
                    @Override
                    public boolean getAsBoolean() {
                        return true;
                    }
                }
        );
        PlayerStateHandle<Map<String, Integer>> handle = service.register(
                fakePlugin("LmSkillView"),
                new BlockingSkillLevelsStore(loadStarted, releaseLoad),
                new PlayerStateSyncOptions("skill-upgrade-levels", false, true, 3000L)
        );

        java.util.concurrent.CompletableFuture<PlayerStateLoadState> pendingLoad = handle.ensureLoaded(PLAYER_ID);
        assertTrue(loadStarted.await(5, TimeUnit.SECONDS));
        Thread releaser = delayedRelease(releaseLoad);

        long startedAt = System.nanoTime();
        assertTrue(!handle.flushAll(5000L));
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);

        assertTrue("flushAll should fail fast on primary thread, elapsed=" + elapsedMillis, elapsedMillis < 150L);
        releaser.join(5000L);
        pendingLoad.get(5, TimeUnit.SECONDS);
    }

    @Test
    public void releaseFailsFastOnPrimaryThreadWhenWorkIsPending() throws Exception {
        CountDownLatch loadStarted = new CountDownLatch(1);
        CountDownLatch releaseLoad = new CountDownLatch(1);
        DefaultPlayerStateSyncService service = new DefaultPlayerStateSyncService(
                fakePlugin("LmCore"),
                databases,
                new TestServerIdentity("server-a"),
                redis,
                json,
                new BooleanSupplier() {
                    @Override
                    public boolean getAsBoolean() {
                        return true;
                    }
                }
        );
        PlayerStateHandle<Map<String, Integer>> handle = service.register(
                fakePlugin("LmSkillView"),
                new BlockingSkillLevelsStore(loadStarted, releaseLoad),
                new PlayerStateSyncOptions("skill-upgrade-levels", false, true, 3000L)
        );

        java.util.concurrent.CompletableFuture<PlayerStateLoadState> pendingLoad = handle.ensureLoaded(PLAYER_ID);
        assertTrue(loadStarted.await(5, TimeUnit.SECONDS));
        Thread releaser = delayedRelease(releaseLoad);

        long startedAt = System.nanoTime();
        assertTrue(!handle.release(PLAYER_ID, true, 5000L));
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);

        assertTrue("release should fail fast on primary thread, elapsed=" + elapsedMillis, elapsedMillis < 150L);
        releaser.join(5000L);
        pendingLoad.get(5, TimeUnit.SECONDS);
    }

    private void initializeSkillLevelTable(String targetJdbcUrl) throws Exception {
        try (Connection connection = DriverManager.getConnection(targetJdbcUrl);
             Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE skill_levels (" +
                    "uuid VARCHAR(36) NOT NULL," +
                    "skill_id VARCHAR(64) NOT NULL," +
                    "level INT NOT NULL," +
                    "PRIMARY KEY (uuid, skill_id))");
            statement.execute("CREATE TABLE skill_titles (" +
                    "uuid VARCHAR(36) NOT NULL," +
                    "title_id VARCHAR(64) NOT NULL," +
                    "level INT NOT NULL," +
                    "PRIMARY KEY (uuid, title_id))");
        }
    }

    private int readLevel(String skillId) throws Exception {
        try (Connection connection = DriverManager.getConnection(jdbcUrl);
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT level FROM skill_levels WHERE uuid = ? AND skill_id = ?")) {
            statement.setString(1, PLAYER_ID.toString());
            statement.setString(2, skillId);
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next() ? resultSet.getInt(1) : -1;
            }
        }
    }

    private int countSelftestRows(UUID playerId) throws Exception {
        try (Connection connection = DriverManager.getConnection(jdbcUrl);
             Statement ensure = connection.createStatement()) {
            ensure.execute("CREATE TABLE IF NOT EXISTS lmcore_player_state_selftest ("
                    + "player_uuid VARCHAR(36) NOT NULL PRIMARY KEY,"
                    + "marker VARCHAR(96) NOT NULL,"
                    + "state_value INT NOT NULL,"
                    + "updated_at BIGINT NOT NULL"
                    + ")");
        }
        try (Connection connection = DriverManager.getConnection(jdbcUrl);
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT COUNT(*) FROM lmcore_player_state_selftest WHERE player_uuid = ?")) {
            statement.setString(1, playerId.toString());
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next() ? resultSet.getInt(1) : 0;
            }
        }
    }

    private Thread delayedRelease(final CountDownLatch latch) {
        Thread releaser = new Thread(() -> {
            try {
                Thread.sleep(200L);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            latch.countDown();
        });
        releaser.setDaemon(true);
        releaser.start();
        return releaser;
    }

    private void backdateSessionTouchedAt(UUID playerId, long touchedAt) throws Exception {
        try (Connection connection = DriverManager.getConnection(jdbcUrl);
             PreparedStatement statement = connection.prepareStatement(
                     "UPDATE lmcore_player_state_session SET touched_at = ? WHERE player_uuid = ?")) {
            statement.setLong(1, touchedAt);
            statement.setString(2, playerId.toString());
            statement.executeUpdate();
        }
    }

    private void replaceSession(UUID playerId, String sessionId, String ownerServerId) throws Exception {
        try (Connection connection = DriverManager.getConnection(jdbcUrl);
             PreparedStatement statement = connection.prepareStatement(
                     "UPDATE lmcore_player_state_session SET session_id = ?, owner_server_id = ? WHERE player_uuid = ?")) {
            statement.setString(1, sessionId);
            statement.setString(2, ownerServerId);
            statement.setString(3, playerId.toString());
            statement.executeUpdate();
        }
    }

    private String readSessionId(UUID playerId) throws Exception {
        try (Connection connection = DriverManager.getConnection(jdbcUrl);
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT session_id FROM lmcore_player_state_session WHERE player_uuid = ?")) {
            statement.setString(1, playerId.toString());
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next() ? resultSet.getString(1) : null;
            }
        }
    }

    private String readSessionLoadState(UUID playerId) throws Exception {
        try (Connection connection = DriverManager.getConnection(jdbcUrl);
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT load_state FROM lmcore_player_state_session WHERE player_uuid = ?")) {
            statement.setString(1, playerId.toString());
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next() ? resultSet.getString(1) : null;
            }
        }
    }

    private String readSessionTransferId(UUID playerId) throws Exception {
        try (Connection connection = DriverManager.getConnection(jdbcUrl);
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT transfer_id FROM lmcore_player_state_session WHERE player_uuid = ?")) {
            statement.setString(1, playerId.toString());
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next() ? resultSet.getString(1) : null;
            }
        }
    }

    private String readTransferIntentState(String transferId) throws Exception {
        try (Connection connection = DriverManager.getConnection(jdbcUrl);
             PreparedStatement statement = connection.prepareStatement(
                      "SELECT state FROM lmcore_player_state_transfer WHERE transfer_id = ?")) {
            statement.setString(1, transferId);
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next() ? resultSet.getString(1) : null;
            }
        }
    }

    private int countTransferIntentState(String transferId, String state) throws Exception {
        try (Connection connection = DriverManager.getConnection(jdbcUrl);
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT COUNT(*) FROM lmcore_player_state_transfer WHERE transfer_id = ? AND state = ?")) {
            statement.setString(1, transferId);
            statement.setString(2, state);
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next() ? resultSet.getInt(1) : 0;
            }
        }
    }

    private String readTransferFencingToken(String transferId) throws Exception {
        try (Connection connection = DriverManager.getConnection(jdbcUrl);
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT fencing_token FROM lmcore_player_state_transfer WHERE transfer_id = ?")) {
            statement.setString(1, transferId);
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next() ? resultSet.getString(1) : null;
            }
        }
    }

    private long readLeaseEpoch(UUID playerId) throws Exception {
        try (Connection connection = DriverManager.getConnection(jdbcUrl);
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT lease_epoch FROM lmcore_player_state_session WHERE player_uuid = ?")) {
            statement.setString(1, playerId.toString());
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next() ? resultSet.getLong(1) : -1L;
            }
        }
    }

    private String readSessionOwner(UUID playerId) throws Exception {
        try (Connection connection = DriverManager.getConnection(jdbcUrl);
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT owner_server_id FROM lmcore_player_state_session WHERE player_uuid = ?")) {
            statement.setString(1, playerId.toString());
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next() ? resultSet.getString(1) : null;
            }
        }
    }

    private boolean columnExists(String targetJdbcUrl, String tableName, String columnName) throws Exception {
        try (Connection connection = DriverManager.getConnection(targetJdbcUrl);
             ResultSet resultSet = connection.getMetaData().getColumns(
                     null,
                     null,
                     tableName.toUpperCase(java.util.Locale.ENGLISH),
                     columnName.toUpperCase(java.util.Locale.ENGLISH))) {
            return resultSet.next();
        }
    }

    private void waitForLoadState(PlayerStateHandle<?> handle, UUID playerId, PlayerStateLoadState expected) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            if (handle.loadState(playerId) == expected) {
                return;
            }
            Thread.sleep(25L);
        }
        assertEquals(expected, handle.loadState(playerId));
    }

    private org.bukkit.plugin.Plugin fakePlugin(final String name) {
        final org.bukkit.plugin.PluginDescriptionFile description =
                new org.bukkit.plugin.PluginDescriptionFile(name, "1.0.0", "example.Main");
        final Logger logger = Logger.getLogger(name);
        InvocationHandler handler = new InvocationHandler() {
            @Override
            public Object invoke(Object proxy, Method method, Object[] args) {
                String methodName = method.getName();
                if ("getDescription".equals(methodName)) {
                    return description;
                }
                if ("getName".equals(methodName)) {
                    return name;
                }
                if ("getLogger".equals(methodName)) {
                    return logger;
                }
                if ("isEnabled".equals(methodName)) {
                    return true;
                }
                if ("hashCode".equals(methodName)) {
                    return System.identityHashCode(proxy);
                }
                if ("equals".equals(methodName)) {
                    return proxy == args[0];
                }
                if ("toString".equals(methodName)) {
                    return "FakePlugin(" + name + ")";
                }
                Class<?> returnType = method.getReturnType();
                if (returnType.equals(boolean.class)) {
                    return false;
                }
                if (returnType.equals(int.class)) {
                    return 0;
                }
                if (returnType.equals(long.class)) {
                    return 0L;
                }
                return null;
            }
        };
        return (org.bukkit.plugin.Plugin) Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[]{org.bukkit.plugin.Plugin.class},
                handler
        );
    }

    private String rootMessage(Throwable throwable) {
        Throwable current = throwable;
        while (current.getCause() != null) {
            current = current.getCause();
        }
        return current.getMessage() == null ? current.getClass().getSimpleName() : current.getMessage();
    }

    private static class SkillLevelsStore implements PlayerStateStore<Map<String, Integer>> {
        @Override
        public String stateKey() {
            return "skill-upgrade-levels";
        }

        @Override
        public Map<String, Integer> load(Connection conn, UUID playerId) throws Exception {
            Map<String, Integer> result = new HashMap<String, Integer>();
            try (PreparedStatement statement = conn.prepareStatement(
                    "SELECT skill_id, level FROM skill_levels WHERE uuid = ?")) {
                statement.setString(1, playerId.toString());
                try (ResultSet resultSet = statement.executeQuery()) {
                    while (resultSet.next()) {
                        result.put(resultSet.getString("skill_id"), resultSet.getInt("level"));
                    }
                }
            }
            return result;
        }

        @Override
        public void replace(Connection conn, UUID playerId, Map<String, Integer> snapshot) throws Exception {
            try (PreparedStatement delete = conn.prepareStatement("DELETE FROM skill_levels WHERE uuid = ?")) {
                delete.setString(1, playerId.toString());
                delete.executeUpdate();
            }
            try (PreparedStatement insert = conn.prepareStatement(
                    "INSERT INTO skill_levels (uuid, skill_id, level) VALUES (?, ?, ?)")) {
                for (Map.Entry<String, Integer> entry : snapshot.entrySet()) {
                    insert.setString(1, playerId.toString());
                    insert.setString(2, entry.getKey());
                    insert.setInt(3, entry.getValue());
                    insert.addBatch();
                }
                insert.executeBatch();
            }
        }
    }

    private static final class SkillTitlesStore implements PlayerStateStore<Map<String, Integer>> {
        @Override
        public String stateKey() {
            return "skill-title-levels";
        }

        @Override
        public Map<String, Integer> load(Connection conn, UUID playerId) throws Exception {
            Map<String, Integer> result = new HashMap<String, Integer>();
            try (PreparedStatement statement = conn.prepareStatement(
                    "SELECT title_id, level FROM skill_titles WHERE uuid = ?")) {
                statement.setString(1, playerId.toString());
                try (ResultSet resultSet = statement.executeQuery()) {
                    while (resultSet.next()) {
                        result.put(resultSet.getString("title_id"), resultSet.getInt("level"));
                    }
                }
            }
            return result;
        }

        @Override
        public void replace(Connection conn, UUID playerId, Map<String, Integer> snapshot) throws Exception {
            try (PreparedStatement delete = conn.prepareStatement("DELETE FROM skill_titles WHERE uuid = ?")) {
                delete.setString(1, playerId.toString());
                delete.executeUpdate();
            }
            try (PreparedStatement insert = conn.prepareStatement(
                    "INSERT INTO skill_titles (uuid, title_id, level) VALUES (?, ?, ?)")) {
                for (Map.Entry<String, Integer> entry : snapshot.entrySet()) {
                    insert.setString(1, playerId.toString());
                    insert.setString(2, entry.getKey());
                    insert.setInt(3, entry.getValue());
                    insert.addBatch();
                }
                insert.executeBatch();
            }
        }
    }

    private static final class BlockingSkillLevelsStore extends SkillLevelsStore {
        private final CountDownLatch started;
        private final CountDownLatch release;

        private BlockingSkillLevelsStore(CountDownLatch started, CountDownLatch release) {
            this.started = started;
            this.release = release;
        }

        @Override
        public Map<String, Integer> load(Connection conn, UUID playerId) throws Exception {
            started.countDown();
            if (!release.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("timed out waiting for release");
            }
            return super.load(conn, playerId);
        }
    }

    private static final class BlockingOnePlayerSkillLevelsStore extends SkillLevelsStore {
        private final UUID blockedPlayerId;
        private final CountDownLatch started;
        private final CountDownLatch release;

        private BlockingOnePlayerSkillLevelsStore(UUID blockedPlayerId, CountDownLatch started, CountDownLatch release) {
            this.blockedPlayerId = blockedPlayerId;
            this.started = started;
            this.release = release;
        }

        @Override
        public Map<String, Integer> load(Connection conn, UUID playerId) throws Exception {
            if (blockedPlayerId.equals(playerId)) {
                started.countDown();
                if (!release.await(5, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("timed out waiting for one-player load release");
                }
            }
            return super.load(conn, playerId);
        }
    }

    private static final class BlockingReplaceSkillLevelsStore extends SkillLevelsStore {
        private final CountDownLatch started;
        private final CountDownLatch release;

        private BlockingReplaceSkillLevelsStore(CountDownLatch started, CountDownLatch release) {
            this.started = started;
            this.release = release;
        }

        @Override
        public void replace(Connection conn, UUID playerId, Map<String, Integer> snapshot) throws Exception {
            started.countDown();
            if (!release.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("timed out waiting for replace release");
            }
            super.replace(conn, playerId, snapshot);
        }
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
            return "test";
        }

        @Override
        public String serverDisplayName() {
            return serverId;
        }

        @Override
        public String statusMessage() {
            return "ok";
        }
    }

    private static final class TestJsonService implements JsonService {
        private final Gson gson = new GsonBuilder().disableHtmlEscaping().create();

        @Override
        public Gson gson() {
            return gson;
        }

        @Override
        public String toJson(Object value) {
            return gson.toJson(value);
        }

        @Override
        public <T> T fromJson(String json, Class<T> type) {
            return gson.fromJson(json, type);
        }

        @Override
        public JsonObject parseObject(String json) {
            return new JsonParser().parse(json).getAsJsonObject();
        }
    }

    private static final class TestDatabaseRegistry implements DatabaseRegistryService {
        private final TestDatabaseService service;

        private TestDatabaseRegistry(String jdbcUrl) {
            this.service = new TestDatabaseService(jdbcUrl, true);
        }

        private TestDatabaseRegistry(TestDatabaseService service) {
            this.service = service;
        }

        public TestDatabaseRegistry unavailable() {
            return new TestDatabaseRegistry(new TestDatabaseService(service.jdbcUrl(), false));
        }

        @Override
        public DatabaseService database() {
            return service;
        }

        @Override
        public DatabaseService database(String profileName) {
            return service;
        }

        @Override
        public List<String> configuredProfiles() {
            return Collections.singletonList("default");
        }

        @Override
        public boolean isLegacyConfigDetected() {
            return false;
        }

        public void close() {
        }
    }

    private static final class SingleServiceDatabaseRegistry implements DatabaseRegistryService {
        private final DatabaseService service;

        private SingleServiceDatabaseRegistry(DatabaseService service) {
            this.service = service;
        }

        @Override
        public DatabaseService database() {
            return service;
        }

        @Override
        public DatabaseService database(String profileName) {
            return service;
        }

        @Override
        public List<String> configuredProfiles() {
            return Collections.singletonList("default");
        }

        @Override
        public boolean isLegacyConfigDetected() {
            return false;
        }
    }

    private static final class MutableDatabaseRegistry implements DatabaseRegistryService {
        private volatile DatabaseService service;

        private MutableDatabaseRegistry(DatabaseService service) {
            this.service = service;
        }

        private void use(DatabaseService service) {
            this.service = service;
        }

        @Override
        public DatabaseService database() {
            return service;
        }

        @Override
        public DatabaseService database(String profileName) {
            return service;
        }

        @Override
        public List<String> configuredProfiles() {
            return Collections.singletonList("default");
        }

        @Override
        public boolean isLegacyConfigDetected() {
            return false;
        }
    }

    private static final class SwitchableDatabaseRegistry implements DatabaseRegistryService {
        private final TestDatabaseService primary;
        private final TestDatabaseService secondary;
        private volatile TestDatabaseService active;

        private SwitchableDatabaseRegistry(String primaryJdbcUrl, String secondaryJdbcUrl) {
            this.primary = new TestDatabaseService(primaryJdbcUrl, true);
            this.secondary = new TestDatabaseService(secondaryJdbcUrl, true);
            this.active = primary;
        }

        private void useSecondary() {
            this.active = secondary;
        }

        @Override
        public DatabaseService database() {
            return active;
        }

        @Override
        public DatabaseService database(String profileName) {
            return active;
        }

        @Override
        public List<String> configuredProfiles() {
            return Collections.singletonList("default");
        }

        @Override
        public boolean isLegacyConfigDetected() {
            return false;
        }
    }

    private static final class TestDatabaseService implements DatabaseService {
        private final String jdbcUrl;
        private final boolean available;

        private TestDatabaseService(String jdbcUrl, boolean available) {
            this.jdbcUrl = jdbcUrl;
            this.available = available;
        }

        @Override
        public boolean isEnabled() {
            return available;
        }

        @Override
        public boolean isAvailable() {
            return available;
        }

        @Override
        public Connection getConnection() throws java.sql.SQLException {
            if (!available) {
                throw new java.sql.SQLException("database unavailable");
            }
            return DriverManager.getConnection(jdbcUrl);
        }

        @Override
        public boolean testConnection() {
            if (!available) {
                return false;
            }
            try (Connection ignored = DriverManager.getConnection(jdbcUrl)) {
                return true;
            } catch (Exception exception) {
                return false;
            }
        }

        @Override
        public String jdbcUrl() {
            return jdbcUrl;
        }

        @Override
        public String driverClassName() {
            return "org.h2.Driver";
        }

        @Override
        public String statusMessage() {
            return available ? "ok" : "unavailable";
        }
    }

    private static final class QueryTimeoutRecordingDatabaseService implements DatabaseService {
        private final TestDatabaseService delegate;
        private final List<Integer> queryTimeouts = new CopyOnWriteArrayList<Integer>();

        private QueryTimeoutRecordingDatabaseService(TestDatabaseService delegate) {
            this.delegate = delegate;
        }

        @Override
        public boolean isEnabled() {
            return delegate.isEnabled();
        }

        @Override
        public boolean isAvailable() {
            return delegate.isAvailable();
        }

        @Override
        public Connection getConnection() throws SQLException {
            return wrapConnection(delegate.getConnection());
        }

        @Override
        public boolean testConnection() {
            return delegate.testConnection();
        }

        @Override
        public String jdbcUrl() {
            return delegate.jdbcUrl();
        }

        @Override
        public String driverClassName() {
            return delegate.driverClassName();
        }

        @Override
        public String statusMessage() {
            return delegate.statusMessage();
        }

        private List<Integer> queryTimeouts() {
            return queryTimeouts;
        }

        private Connection wrapConnection(Connection connection) {
            InvocationHandler handler = new InvocationHandler() {
                @Override
                public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
                    Object result = invokeTarget(connection, method, args);
                    if (result instanceof Statement && createsStatement(method.getName())) {
                        return wrapStatement((Statement) result);
                    }
                    return result;
                }
            };
            return (Connection) Proxy.newProxyInstance(
                    getClass().getClassLoader(),
                    new Class<?>[]{Connection.class},
                    handler
            );
        }

        private boolean createsStatement(String methodName) {
            return "createStatement".equals(methodName)
                    || "prepareStatement".equals(methodName)
                    || "prepareCall".equals(methodName);
        }

        private Statement wrapStatement(Statement statement) {
            InvocationHandler handler = new InvocationHandler() {
                @Override
                public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
                    if ("setQueryTimeout".equals(method.getName())
                            && args != null
                            && args.length == 1
                            && args[0] instanceof Integer) {
                        queryTimeouts.add((Integer) args[0]);
                    }
                    return invokeTarget(statement, method, args);
                }
            };
            Class<?> statementInterface = statement instanceof PreparedStatement
                    ? PreparedStatement.class
                    : Statement.class;
            return (Statement) Proxy.newProxyInstance(
                    getClass().getClassLoader(),
                    new Class<?>[]{statementInterface},
                    handler
            );
        }

        private Object invokeTarget(Object target, Method method, Object[] args) throws Throwable {
            try {
                return method.invoke(target, args);
            } catch (InvocationTargetException exception) {
                throw exception.getTargetException();
            }
        }
    }

    private static final class CountingCoordinatorSchemaDatabaseService implements DatabaseService {
        private final TestDatabaseService delegate;
        private final AtomicInteger sessionTableCreates = new AtomicInteger();

        private CountingCoordinatorSchemaDatabaseService(TestDatabaseService delegate) {
            this.delegate = delegate;
        }

        @Override
        public boolean isEnabled() {
            return delegate.isEnabled();
        }

        @Override
        public boolean isAvailable() {
            return delegate.isAvailable();
        }

        @Override
        public Connection getConnection() throws SQLException {
            return wrapConnection(delegate.getConnection());
        }

        @Override
        public boolean testConnection() {
            return delegate.testConnection();
        }

        @Override
        public String jdbcUrl() {
            return delegate.jdbcUrl();
        }

        @Override
        public String driverClassName() {
            return delegate.driverClassName();
        }

        @Override
        public String statusMessage() {
            return delegate.statusMessage();
        }

        private int sessionTableCreateCount() {
            return sessionTableCreates.get();
        }

        private Connection wrapConnection(Connection connection) {
            InvocationHandler handler = new InvocationHandler() {
                @Override
                public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
                    Object result = invokeTarget(connection, method, args);
                    if (result instanceof Statement && createsStatement(method.getName())) {
                        return wrapStatement((Statement) result);
                    }
                    return result;
                }
            };
            return (Connection) Proxy.newProxyInstance(
                    getClass().getClassLoader(),
                    new Class<?>[]{Connection.class},
                    handler
            );
        }

        private boolean createsStatement(String methodName) {
            return "createStatement".equals(methodName)
                    || "prepareStatement".equals(methodName)
                    || "prepareCall".equals(methodName);
        }

        private Statement wrapStatement(Statement statement) {
            InvocationHandler handler = new InvocationHandler() {
                @Override
                public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
                    if (args != null
                            && args.length > 0
                            && args[0] instanceof String
                            && ((String) args[0]).startsWith("CREATE TABLE IF NOT EXISTS lmcore_player_state_session")) {
                        sessionTableCreates.incrementAndGet();
                    }
                    return invokeTarget(statement, method, args);
                }
            };
            Class<?> statementType = statement instanceof PreparedStatement ? PreparedStatement.class : Statement.class;
            return (Statement) Proxy.newProxyInstance(
                    getClass().getClassLoader(),
                    new Class<?>[]{statementType},
                    handler
            );
        }

        private Object invokeTarget(Object target, Method method, Object[] args) throws Throwable {
            try {
                return method.invoke(target, args);
            } catch (InvocationTargetException exception) {
                throw exception.getTargetException();
            }
        }
    }

    private static final class FaultInjectingDatabaseService implements DatabaseService {
        private final TestDatabaseService delegate;
        private final String sqlToken;
        private final SQLException failure;
        private final AtomicInteger remainingFailures = new AtomicInteger(1);

        private FaultInjectingDatabaseService(TestDatabaseService delegate, String sqlToken, SQLException failure) {
            this.delegate = delegate;
            this.sqlToken = normalizeSql(sqlToken);
            this.failure = failure;
        }

        @Override
        public boolean isEnabled() {
            return delegate.isEnabled();
        }

        @Override
        public boolean isAvailable() {
            return delegate.isAvailable();
        }

        @Override
        public Connection getConnection() throws SQLException {
            return wrapConnection(delegate.getConnection());
        }

        @Override
        public boolean testConnection() {
            return delegate.testConnection();
        }

        @Override
        public String jdbcUrl() {
            return delegate.jdbcUrl();
        }

        @Override
        public String driverClassName() {
            return delegate.driverClassName();
        }

        @Override
        public String statusMessage() {
            return delegate.statusMessage();
        }

        private Connection wrapConnection(Connection connection) {
            InvocationHandler handler = new InvocationHandler() {
                @Override
                public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
                    if ("prepareStatement".equals(method.getName())
                            && args != null
                            && args.length > 0
                            && args[0] instanceof String) {
                        PreparedStatement statement = (PreparedStatement) invokeTarget(connection, method, args);
                        String sql = normalizeSql((String) args[0]);
                        if (remainingFailures.get() > 0 && sql.contains(sqlToken)) {
                            return wrapPreparedStatement(statement);
                        }
                        return statement;
                    }
                    return invokeTarget(connection, method, args);
                }
            };
            return (Connection) Proxy.newProxyInstance(
                    getClass().getClassLoader(),
                    new Class<?>[]{Connection.class},
                    handler
            );
        }

        private PreparedStatement wrapPreparedStatement(PreparedStatement statement) {
            InvocationHandler handler = new InvocationHandler() {
                @Override
                public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
                    if ("executeUpdate".equals(method.getName()) && remainingFailures.get() > 0) {
                        remainingFailures.decrementAndGet();
                        throw new SQLException(failure.getMessage(), failure.getSQLState(), failure.getErrorCode());
                    }
                    return invokeTarget(statement, method, args);
                }
            };
            return (PreparedStatement) Proxy.newProxyInstance(
                    getClass().getClassLoader(),
                    new Class<?>[]{PreparedStatement.class},
                    handler
            );
        }

        private Object invokeTarget(Object target, Method method, Object[] args) throws Throwable {
            try {
                return method.invoke(target, args);
            } catch (InvocationTargetException exception) {
                throw exception.getTargetException();
            }
        }

        private static String normalizeSql(String sql) {
            return sql == null ? "" : sql.replaceAll("\\s+", " ").trim().toUpperCase();
        }
    }

    private static final class ZeroUpdateDatabaseService implements DatabaseService {
        private final TestDatabaseService delegate;
        private final String sqlToken;
        private final AtomicInteger remainingZeroUpdates = new AtomicInteger(1);

        private ZeroUpdateDatabaseService(TestDatabaseService delegate, String sqlToken) {
            this.delegate = delegate;
            this.sqlToken = normalizeSql(sqlToken);
        }

        @Override
        public boolean isEnabled() {
            return delegate.isEnabled();
        }

        @Override
        public boolean isAvailable() {
            return delegate.isAvailable();
        }

        @Override
        public Connection getConnection() throws SQLException {
            return wrapConnection(delegate.getConnection());
        }

        @Override
        public boolean testConnection() {
            return delegate.testConnection();
        }

        @Override
        public String jdbcUrl() {
            return delegate.jdbcUrl();
        }

        @Override
        public String driverClassName() {
            return delegate.driverClassName();
        }

        @Override
        public String statusMessage() {
            return delegate.statusMessage();
        }

        private Connection wrapConnection(Connection connection) {
            InvocationHandler handler = new InvocationHandler() {
                @Override
                public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
                    if ("prepareStatement".equals(method.getName())
                            && args != null
                            && args.length > 0
                            && args[0] instanceof String) {
                        PreparedStatement statement = (PreparedStatement) invokeTarget(connection, method, args);
                        String sql = normalizeSql((String) args[0]);
                        if (remainingZeroUpdates.get() > 0 && sql.contains(sqlToken)) {
                            return wrapPreparedStatement(statement);
                        }
                        return statement;
                    }
                    return invokeTarget(connection, method, args);
                }
            };
            return (Connection) Proxy.newProxyInstance(
                    getClass().getClassLoader(),
                    new Class<?>[]{Connection.class},
                    handler
            );
        }

        private PreparedStatement wrapPreparedStatement(PreparedStatement statement) {
            InvocationHandler handler = new InvocationHandler() {
                @Override
                public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
                    if ("executeUpdate".equals(method.getName()) && remainingZeroUpdates.get() > 0) {
                        remainingZeroUpdates.decrementAndGet();
                        return 0;
                    }
                    return invokeTarget(statement, method, args);
                }
            };
            return (PreparedStatement) Proxy.newProxyInstance(
                    getClass().getClassLoader(),
                    new Class<?>[]{PreparedStatement.class},
                    handler
            );
        }

        private Object invokeTarget(Object target, Method method, Object[] args) throws Throwable {
            try {
                return method.invoke(target, args);
            } catch (InvocationTargetException exception) {
                throw exception.getTargetException();
            }
        }

        private static String normalizeSql(String sql) {
            return sql == null ? "" : sql.replaceAll("\\s+", " ").trim().toUpperCase();
        }
    }

    private static final class BlockingDeleteDatabaseService implements DatabaseService {
        private final TestDatabaseService delegate;
        private final CountDownLatch deleteStarted;
        private final CountDownLatch unblockDelete;
        private final AtomicInteger remainingBlocks = new AtomicInteger(1);

        private BlockingDeleteDatabaseService(TestDatabaseService delegate,
                                              CountDownLatch deleteStarted,
                                              CountDownLatch unblockDelete) {
            this.delegate = delegate;
            this.deleteStarted = deleteStarted;
            this.unblockDelete = unblockDelete;
        }

        @Override
        public boolean isEnabled() {
            return delegate.isEnabled();
        }

        @Override
        public boolean isAvailable() {
            return delegate.isAvailable();
        }

        @Override
        public Connection getConnection() throws SQLException {
            return wrapConnection(delegate.getConnection());
        }

        @Override
        public boolean testConnection() {
            return delegate.testConnection();
        }

        @Override
        public String jdbcUrl() {
            return delegate.jdbcUrl();
        }

        @Override
        public String driverClassName() {
            return delegate.driverClassName();
        }

        @Override
        public String statusMessage() {
            return delegate.statusMessage();
        }

        private Connection wrapConnection(Connection connection) {
            InvocationHandler handler = new InvocationHandler() {
                @Override
                public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
                    if ("prepareStatement".equals(method.getName())
                            && args != null
                            && args.length > 0
                            && args[0] instanceof String) {
                        PreparedStatement statement = (PreparedStatement) invokeTarget(connection, method, args);
                        String sql = normalizeSql((String) args[0]);
                        if (sql.contains("DELETE FROM LMCORE_PLAYER_STATE_SESSION")) {
                            return wrapPreparedStatement(statement);
                        }
                        return statement;
                    }
                    return invokeTarget(connection, method, args);
                }
            };
            return (Connection) Proxy.newProxyInstance(
                    getClass().getClassLoader(),
                    new Class<?>[]{Connection.class},
                    handler
            );
        }

        private PreparedStatement wrapPreparedStatement(PreparedStatement statement) {
            InvocationHandler handler = new InvocationHandler() {
                @Override
                public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
                    if ("executeUpdate".equals(method.getName()) && remainingBlocks.getAndDecrement() > 0) {
                        deleteStarted.countDown();
                        if (!unblockDelete.await(5, TimeUnit.SECONDS)) {
                            throw new SQLException("timed out waiting for delete unblock");
                        }
                    }
                    return invokeTarget(statement, method, args);
                }
            };
            return (PreparedStatement) Proxy.newProxyInstance(
                    getClass().getClassLoader(),
                    new Class<?>[]{PreparedStatement.class},
                    handler
            );
        }

        private Object invokeTarget(Object target, Method method, Object[] args) throws Throwable {
            try {
                return method.invoke(target, args);
            } catch (InvocationTargetException exception) {
                throw exception.getTargetException();
            }
        }

        private static String normalizeSql(String sql) {
            return sql == null ? "" : sql.replaceAll("\\s+", " ").trim().toUpperCase();
        }
    }

    private static final class FakeRedisEventService implements RedisEventService {
        private final Map<String, CopyOnWriteArrayList<RedisEventHandler>> handlers =
                new HashMap<String, CopyOnWriteArrayList<RedisEventHandler>>();

        @Override
        public RedisSubscription subscribe(org.bukkit.plugin.Plugin owner, String topic, RedisEventHandler handler) {
            CopyOnWriteArrayList<RedisEventHandler> bucket = handlers.get(topic);
            if (bucket == null) {
                bucket = new CopyOnWriteArrayList<RedisEventHandler>();
                handlers.put(topic, bucket);
            }
            bucket.add(handler);
            return new FakeRedisSubscription(topic, bucket, handler);
        }

        @Override
        public void publish(org.bukkit.plugin.Plugin owner, RedisEventEnvelope envelope) {
            CopyOnWriteArrayList<RedisEventHandler> bucket = handlers.get(envelope.topic());
            if (bucket == null) {
                return;
            }
            for (RedisEventHandler handler : bucket) {
                handler.handle(envelope);
            }
        }

        @Override
        public boolean enabled() {
            return true;
        }

        @Override
        public boolean operational() {
            return true;
        }

        @Override
        public String statusMessage() {
            return "ok";
        }

        @Override
        public List<String> topics() {
            return new ArrayList<String>(handlers.keySet());
        }
    }

    private static final class FakeRedisSubscription implements RedisSubscription {
        private final String topic;
        private final CopyOnWriteArrayList<RedisEventHandler> bucket;
        private final RedisEventHandler handler;
        private boolean closed;

        private FakeRedisSubscription(String topic, CopyOnWriteArrayList<RedisEventHandler> bucket, RedisEventHandler handler) {
            this.topic = topic;
            this.bucket = bucket;
            this.handler = handler;
        }

        @Override
        public String topic() {
            return topic;
        }

        @Override
        public boolean closed() {
            return closed;
        }

        @Override
        public void close() {
            closed = true;
            bucket.remove(handler);
        }
    }
}
