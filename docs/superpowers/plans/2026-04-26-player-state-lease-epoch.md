# Player State Lease Epoch Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 给 `PlayerStateSyncService` 增加 `lease_epoch` fencing，让旧服延迟到达的 `save`、`heartbeat`、`release` 在新服接管后只能更新 0 行，不能覆盖或删除新 session。

**Architecture:** 数据库 session 行继续是事实源，但每次成功获取租约都会获得一个单调递增的 `lease_epoch`。本地 `Entry` 保存 `session_id + lease_epoch`，后续所有写路径必须同时匹配两者；不使用 MySQL 长事务锁或 `GET_LOCK`。

**Tech Stack:** Java 8, Bukkit 1.12.2, Maven, H2 MySQL mode tests, JDBC short transactions.

---

## Scope

本计划只做 V2 Phase 1：`lease_epoch` fencing。不要在本阶段实现 transfer intent、协议 intent mode、Waterfall 行为变更或 Redis 新事件。

## File Map

- Modify: `src/main/java/cc/mcstory/lmcore/internal/playerstate/DefaultPlayerStateSyncService.java`
- Modify: `src/test/java/cc/mcstory/lmcore/internal/playerstate/DefaultPlayerStateSyncServiceTest.java`
- Modify: `knowledge/tasks/current-task.md`
- Optional docs update after implementation: `knowledge/07-player-state-v2-plan.md`

## Behavioral Contract

- 新表创建时 `lmcore_player_state_session` 必须包含 `lease_epoch BIGINT NOT NULL DEFAULT 0`。
- 老表缺列时，`ensureCoordinatorTables(...)` 必须自动 `ALTER TABLE` 补列；重复列异常必须安全忽略。
- 新 session 插入时使用 `lease_epoch = 1`。
- 接管现有 session 时使用 `lease_epoch = lease_epoch + 1`，并把递增后的 epoch 写入本地 `Entry`。
- `saveNow`、`touchSession`、`heartbeatNow`、`releaseNow` 的 SQL 条件必须包含 `session_id` 和 `lease_epoch`。
- 旧源服在新服接管后执行 `save` 返回 `STALE_SESSION`，执行 `heartbeat` 标记 `STALE`，执行 `release` 返回 `false` 且不删除新 session。

---

### Task 1: Add Failing Tests For Lease Epoch Contract

**Files:**
- Modify: `src/test/java/cc/mcstory/lmcore/internal/playerstate/DefaultPlayerStateSyncServiceTest.java`

- [ ] **Step 1: Add helpers for reading session epoch and owner**

Add these helper methods near existing `readSessionId(...)` / session helper methods:

```java
private long readLeaseEpoch(UUID playerId) throws Exception {
    try (Connection conn = DriverManager.getConnection(jdbcUrl);
         PreparedStatement statement = conn.prepareStatement(
                 "SELECT lease_epoch FROM lmcore_player_state_session WHERE plugin_key = ? AND state_key = ? AND player_uuid = ?")) {
        statement.setString(1, "LmSkillView");
        statement.setString(2, "skill-upgrade-levels");
        statement.setString(3, playerId.toString());
        try (ResultSet resultSet = statement.executeQuery()) {
            return resultSet.next() ? resultSet.getLong(1) : -1L;
        }
    }
}

private String readSessionOwner(UUID playerId) throws Exception {
    try (Connection conn = DriverManager.getConnection(jdbcUrl);
         PreparedStatement statement = conn.prepareStatement(
                 "SELECT owner_server_id FROM lmcore_player_state_session WHERE plugin_key = ? AND state_key = ? AND player_uuid = ?")) {
        statement.setString(1, "LmSkillView");
        statement.setString(2, "skill-upgrade-levels");
        statement.setString(3, playerId.toString());
        try (ResultSet resultSet = statement.executeQuery()) {
            return resultSet.next() ? resultSet.getString(1) : null;
        }
    }
}
```

- [ ] **Step 2: Add a test for new table DDL**

Add this test after `coordinatorTablesAreRecreatedAfterDatabaseSwitch()`:

```java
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
```

- [ ] **Step 3: Add a test for old table migration**

Add this test after the DDL test. It intentionally creates an old session table without `lease_epoch`, then registers the service so `ensureCoordinatorTables(...)` must migrate it.

```java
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
```

- [ ] **Step 4: Add a test that takeover increments epoch**

Add this test near `latestSessionWinsAndOldWriterIsRejected()`:

```java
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
```

- [ ] **Step 5: Add a test that old source save is fenced after takeover**

Add this test near stale session save tests:

```java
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
```

- [ ] **Step 6: Add tests that old heartbeat and release are fenced after takeover**

Add these tests near heartbeat/release tests:

```java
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

    assertEquals(PlayerStateLoadState.STALE, handleA.loadState(PLAYER_ID));
    assertEquals("server-b", readSessionOwner(PLAYER_ID));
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
```

- [ ] **Step 7: Run tests and confirm they fail before implementation**

Run:

```powershell
mvn "-Dtest=DefaultPlayerStateSyncServiceTest" test
```

Expected before implementation:
- New DDL/migration tests fail because `lease_epoch` does not exist.
- Takeover/save/heartbeat/release tests fail because current code only fences by `session_id`.

---

### Task 2: Add Coordinator Table Migration For lease_epoch

**Files:**
- Modify: `src/main/java/cc/mcstory/lmcore/internal/playerstate/DefaultPlayerStateSyncService.java`
- Test: `src/test/java/cc/mcstory/lmcore/internal/playerstate/DefaultPlayerStateSyncServiceTest.java`

- [ ] **Step 1: Add lease_epoch to CREATE TABLE**

In `ensureCoordinatorTables(...)`, change the session DDL from:

```java
"touched_at BIGINT NOT NULL," +
"PRIMARY KEY (plugin_key, state_key, player_uuid)) ENGINE=InnoDB");
```

to:

```java
"touched_at BIGINT NOT NULL," +
"lease_epoch BIGINT NOT NULL DEFAULT 0," +
"PRIMARY KEY (plugin_key, state_key, player_uuid)) ENGINE=InnoDB");
```

- [ ] **Step 2: Add migration call after CREATE TABLE**

Immediately after the session `CREATE TABLE IF NOT EXISTS ...` statement, call:

```java
ensureSessionLeaseEpochColumn(statement);
```

- [ ] **Step 3: Add duplicate-column detection helpers**

Add these methods near `isDuplicateKey(...)`:

```java
private void ensureSessionLeaseEpochColumn(Statement statement) throws SQLException {
    try {
        statement.execute("ALTER TABLE lmcore_player_state_session " +
                "ADD COLUMN lease_epoch BIGINT NOT NULL DEFAULT 0");
    } catch (SQLException exception) {
        if (!isDuplicateColumn(exception)) {
            throw exception;
        }
    }
}

private boolean isDuplicateColumn(SQLException exception) {
    SQLException current = exception;
    while (current != null) {
        String sqlState = current.getSQLState();
        String message = current.getMessage() == null ? "" : current.getMessage().toLowerCase();
        if ("42S21".equals(sqlState)
                || current.getErrorCode() == 1060
                || current.getErrorCode() == 42121
                || message.contains("duplicate column")
                || message.contains("column already exists")) {
            return true;
        }
        current = current.getNextException();
    }
    return false;
}
```

- [ ] **Step 4: Run DDL tests**

Run:

```powershell
mvn "-Dtest=DefaultPlayerStateSyncServiceTest#coordinatorSessionTableIncludesLeaseEpoch+oldCoordinatorSessionTableIsMigratedWithLeaseEpoch" test
```

Expected: both tests pass.

---

### Task 3: Carry lease_epoch Through Session Acquisition

**Files:**
- Modify: `src/main/java/cc/mcstory/lmcore/internal/playerstate/DefaultPlayerStateSyncService.java`
- Test: `src/test/java/cc/mcstory/lmcore/internal/playerstate/DefaultPlayerStateSyncServiceTest.java`

- [ ] **Step 1: Extend local models**

Change `SessionRow` to include `leaseEpoch`:

```java
private final class SessionRow {
    private final String sessionId;
    private final String ownerServerId;
    private final String loadState;
    private final long touchedAt;
    private final long leaseEpoch;

    private SessionRow(String sessionId, String ownerServerId, String loadState, long touchedAt, long leaseEpoch) {
        this.sessionId = sessionId;
        this.ownerServerId = ownerServerId;
        this.loadState = loadState;
        this.touchedAt = touchedAt;
        this.leaseEpoch = leaseEpoch;
    }
}
```

Change `Entry` to include:

```java
private volatile long leaseEpoch;
```

- [ ] **Step 2: Read lease_epoch from currentSessionRow**

Change the `SELECT` in `currentSessionRow(...)` to:

```java
"SELECT session_id, owner_server_id, load_state, touched_at, lease_epoch " +
        "FROM lmcore_player_state_session WHERE plugin_key = ? AND state_key = ? AND player_uuid = ?"
```

Return:

```java
return new SessionRow(
        resultSet.getString("session_id"),
        resultSet.getString("owner_server_id"),
        resultSet.getString("load_state"),
        resultSet.getLong("touched_at"),
        resultSet.getLong("lease_epoch")
);
```

- [ ] **Step 3: Introduce SessionAcquireResult**

Add near `SessionRow`:

```java
private final class SessionAcquireResult {
    private final boolean acquired;
    private final long leaseEpoch;

    private SessionAcquireResult(boolean acquired, long leaseEpoch) {
        this.acquired = acquired;
        this.leaseEpoch = leaseEpoch;
    }

    private static SessionAcquireResult notAcquired() {
        return new SessionAcquireResult(false, 0L);
    }
}
```

- [ ] **Step 4: Change tryAcquireSession to return the acquired epoch**

Change the signature:

```java
private SessionAcquireResult tryAcquireSession(Connection connection, UUID playerId, String sessionId, long acquiredAt) throws SQLException
```

Change the takeover update SQL to:

```java
"UPDATE lmcore_player_state_session " +
        "SET session_id = ?, owner_server_id = ?, load_state = ?, acquired_at = ?, touched_at = ?, lease_epoch = lease_epoch + 1 " +
        "WHERE plugin_key = ? AND state_key = ? AND player_uuid = ? AND (owner_server_id = ? OR touched_at <= ?)"
```

After a successful update, read the row and return its epoch:

```java
if (update.executeUpdate() > 0) {
    SessionRow acquired = currentSessionRow(connection, playerId);
    if (acquired != null && sessionId.equals(acquired.sessionId)) {
        return new SessionAcquireResult(true, acquired.leaseEpoch);
    }
    return SessionAcquireResult.notAcquired();
}
```

Change the insert SQL to include epoch:

```java
"INSERT INTO lmcore_player_state_session " +
        "(plugin_key, state_key, player_uuid, session_id, owner_server_id, load_state, acquired_at, touched_at, lease_epoch) " +
        "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)"
```

Set:

```java
insert.setLong(9, 1L);
```

Return:

```java
return insert.executeUpdate() > 0 ? new SessionAcquireResult(true, 1L) : SessionAcquireResult.notAcquired();
```

Duplicate-key branch returns:

```java
return SessionAcquireResult.notAcquired();
```

- [ ] **Step 5: Save acquired epoch in loadNow**

Replace:

```java
if (!tryAcquireSession(connection, playerId, newSessionId, now)) {
```

with:

```java
SessionAcquireResult acquired = tryAcquireSession(connection, playerId, newSessionId, now);
if (!acquired.acquired) {
```

When load commits, add:

```java
entry.leaseEpoch = acquired.leaseEpoch;
```

- [ ] **Step 6: Run takeover epoch test**

Run:

```powershell
mvn "-Dtest=DefaultPlayerStateSyncServiceTest#targetTakeoverIncrementsLeaseEpoch" test
```

Expected: pass.

---

### Task 4: Fence save, touch, and heartbeat By lease_epoch

**Files:**
- Modify: `src/main/java/cc/mcstory/lmcore/internal/playerstate/DefaultPlayerStateSyncService.java`
- Test: `src/test/java/cc/mcstory/lmcore/internal/playerstate/DefaultPlayerStateSyncServiceTest.java`

- [ ] **Step 1: Change touchSession signature and SQL**

Change signature:

```java
private boolean touchSession(Connection connection, UUID playerId, String sessionId, long leaseEpoch, String loadState, long touchedAt) throws SQLException
```

Change SQL:

```java
"UPDATE lmcore_player_state_session SET load_state = ?, touched_at = ? " +
        "WHERE plugin_key = ? AND state_key = ? AND player_uuid = ? AND session_id = ? AND lease_epoch = ?"
```

Set the extra parameter:

```java
statement.setLong(7, leaseEpoch);
```

- [ ] **Step 2: Update loadNow touch call**

Replace:

```java
if (!touchSession(connection, playerId, newSessionId, "READY", now)) {
```

with:

```java
if (!touchSession(connection, playerId, newSessionId, acquired.leaseEpoch, "READY", now)) {
```

- [ ] **Step 3: Update saveNow session validation**

Capture epoch with the local snapshot:

```java
long leaseEpoch;
synchronized (entry) {
    ...
    leaseEpoch = entry.leaseEpoch;
}
```

Replace `currentSessionId(...)` validation with:

```java
SessionRow currentSession = currentSessionRow(connection, playerId);
if (currentSession == null
        || !sessionId.equals(currentSession.sessionId)
        || currentSession.leaseEpoch != leaseEpoch) {
    connection.rollback();
    synchronized (entry) {
        entry.loadState = PlayerStateLoadState.STALE;
    }
    return PlayerStateSaveResult.STALE_SESSION;
}
```

Change save touch call to:

```java
if (!touchSession(connection, playerId, sessionId, leaseEpoch, "READY", now)) {
```

- [ ] **Step 4: Update heartbeatNow**

Capture `sessionId` and `leaseEpoch` before opening the connection:

```java
String sessionId = entry.sessionId;
long leaseEpoch = entry.leaseEpoch;
```

Change heartbeat SQL:

```java
"UPDATE lmcore_player_state_session SET touched_at = ? " +
        "WHERE plugin_key = ? AND state_key = ? AND player_uuid = ? AND session_id = ? AND lease_epoch = ?"
```

Set:

```java
statement.setLong(6, leaseEpoch);
```

Keep the existing stale transition when `executeUpdate() == 0`.

- [ ] **Step 5: Delete currentSessionId helper if unused**

After replacing save validation, remove:

```java
private String currentSessionId(Connection connection, UUID playerId) throws SQLException
```

Only remove it if `rg "currentSessionId" DefaultPlayerStateSyncService.java` has no other references.

- [ ] **Step 6: Run save and heartbeat fencing tests**

Run:

```powershell
mvn "-Dtest=DefaultPlayerStateSyncServiceTest#oldSourceSaveAfterTakeoverReturnsStaleSession+oldSourceHeartbeatAfterTakeoverMarksEntryStale" test
```

Expected: both tests pass.

---

### Task 5: Fence release By lease_epoch

**Files:**
- Modify: `src/main/java/cc/mcstory/lmcore/internal/playerstate/DefaultPlayerStateSyncService.java`
- Test: `src/test/java/cc/mcstory/lmcore/internal/playerstate/DefaultPlayerStateSyncServiceTest.java`

- [ ] **Step 1: Capture epoch in releaseNow**

At the top of `releaseNow(...)`, capture both values:

```java
String sessionId = entry.sessionId;
long leaseEpoch = entry.leaseEpoch;
```

- [ ] **Step 2: Add lease_epoch to DELETE condition**

Replace the delete SQL with:

```java
"DELETE FROM lmcore_player_state_session " +
        "WHERE plugin_key = ? AND state_key = ? AND player_uuid = ? AND session_id = ? AND lease_epoch = ?"
```

Set:

```java
statement.setLong(5, leaseEpoch);
int deleted = statement.executeUpdate();
if (deleted == 0) {
    connection.rollback();
    synchronized (entry) {
        entry.loadState = PlayerStateLoadState.STALE;
    }
    return false;
}
```

- [ ] **Step 3: Keep timeout cancellation semantics**

Leave existing `ReleaseDeadline` checks in place. The only behavior change here is that a delayed release cannot delete a newer target session because the target has a different `lease_epoch`.

- [ ] **Step 4: Run release fencing test**

Run:

```powershell
mvn "-Dtest=DefaultPlayerStateSyncServiceTest#oldSourceReleaseAfterTakeoverCannotDeleteTargetSession+releaseAllTimeoutDoesNotDeleteSessionAfterBlockedDeleteCompletes" test
```

Expected: both tests pass.

---

### Task 6: Full Regression And Knowledge Update

**Files:**
- Modify: `knowledge/tasks/current-task.md`
- Optional modify: `knowledge/07-player-state-v2-plan.md`

- [ ] **Step 1: Run targeted player-state tests**

Run:

```powershell
mvn "-Dtest=DefaultPlayerStateSyncServiceTest" test
```

Expected: `DefaultPlayerStateSyncServiceTest` passes.

- [ ] **Step 2: Run full root tests**

Run:

```powershell
mvn test
```

Expected: all root module tests pass.

- [ ] **Step 3: Run Waterfall bridge tests**

Run:

```powershell
mvn -f waterfall-bridge/pom.xml test
```

Expected: all Waterfall bridge tests pass; no source changes are expected in the bridge for Phase 1.

- [ ] **Step 4: Update current task**

Set `knowledge/tasks/current-task.md` to report:

```markdown
status: phase1-implemented
last_verified: 2026-04-26
```

Add verification evidence with exact command results. If any test is blocked or flaky, record the failing test name and current next action.

- [ ] **Step 5: Commit Phase 1**

Run:

```powershell
git status --short
git add src/main/java/cc/mcstory/lmcore/internal/playerstate/DefaultPlayerStateSyncService.java src/test/java/cc/mcstory/lmcore/internal/playerstate/DefaultPlayerStateSyncServiceTest.java knowledge/tasks/current-task.md knowledge/07-player-state-v2-plan.md
git commit -m "实现玩家状态 lease_epoch fencing"
```

Expected: one V2 commit containing only Phase 1 implementation, tests, and knowledge updates.

---

## Self-Review Checklist

- Every write/delete path uses `session_id + lease_epoch`: `saveNow`, `touchSession`, `heartbeatNow`, `releaseNow`.
- `tryAcquireSession` returns the acquired epoch and never guesses it after commit.
- Old table migration is idempotent for MySQL and H2 MySQL mode.
- No Waterfall protocol or transfer intent code is added in Phase 1.
- No V1 repository files under `F:/mcplugins/LmCore` are modified.
- `mvn "-Dtest=DefaultPlayerStateSyncServiceTest" test`, `mvn test`, and `mvn -f waterfall-bridge/pom.xml test` are recorded before claiming complete.
