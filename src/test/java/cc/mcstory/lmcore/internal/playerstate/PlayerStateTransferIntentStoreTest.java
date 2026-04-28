package cc.mcstory.lmcore.internal.playerstate;

import org.junit.Before;
import org.junit.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class PlayerStateTransferIntentStoreTest {
    private static final String PLUGIN_KEY = "LmSkillView";
    private static final String STATE_KEY = "skill-upgrade-levels";
    private String jdbcUrl;

    @Before
    public void setUp() throws Exception {
        jdbcUrl = "jdbc:h2:mem:playerstate-transfer-" + System.nanoTime() + ";MODE=MySQL;DB_CLOSE_DELAY=-1";
        try (Connection connection = DriverManager.getConnection(jdbcUrl);
             Statement statement = connection.createStatement()) {
            PlayerStateTransferIntentStore.ensureTable(statement);
        }
    }

    @Test
    public void createAndReadTransferIntent() throws Exception {
        UUID playerId = UUID.fromString("00000000-0000-0000-0000-000000000777");
        PlayerStateTransferIntent intent = new PlayerStateTransferIntent(
                PLUGIN_KEY,
                STATE_KEY,
                "00000000-0000-0000-0000-00000000feed",
                playerId,
                "server-a",
                "server-b",
                PlayerStateTransferIntentStore.STATE_REQUESTED,
                "token-1",
                100L,
                500L,
                null,
                null,
                null
        );

        try (Connection connection = DriverManager.getConnection(jdbcUrl)) {
            PlayerStateTransferIntentStore.create(connection, intent);

            PlayerStateTransferIntent loaded = PlayerStateTransferIntentStore.find(connection, PLUGIN_KEY, STATE_KEY, intent.transferId());

            assertNotNull(loaded);
            assertEquals(PLUGIN_KEY, loaded.pluginKey());
            assertEquals(STATE_KEY, loaded.stateKey());
            assertEquals(intent.transferId(), loaded.transferId());
            assertEquals(playerId, loaded.playerId());
            assertEquals("server-a", loaded.sourceServerId());
            assertEquals("server-b", loaded.targetServerId());
            assertEquals(PlayerStateTransferIntentStore.STATE_REQUESTED, loaded.state());
            assertEquals("token-1", loaded.fencingToken());
            assertEquals(100L, loaded.requestedAt());
            assertEquals(500L, loaded.deadlineAt());
            assertNull(loaded.preparedAt());
            assertNull(loaded.committedAt());
            assertNull(loaded.errorCode());
        }
    }

    @Test
    public void updateStateRequiresExpectedState() throws Exception {
        PlayerStateTransferIntent intent = new PlayerStateTransferIntent(
                PLUGIN_KEY,
                STATE_KEY,
                "00000000-0000-0000-0000-00000000cafe",
                UUID.fromString("00000000-0000-0000-0000-000000000778"),
                "server-a",
                "server-b",
                PlayerStateTransferIntentStore.STATE_REQUESTED,
                "token-2",
                200L,
                600L,
                null,
                null,
                null
        );

        try (Connection connection = DriverManager.getConnection(jdbcUrl)) {
            PlayerStateTransferIntentStore.create(connection, intent);

            assertTrue(!PlayerStateTransferIntentStore.updateState(
                    connection,
                    PLUGIN_KEY,
                    STATE_KEY,
                    intent.transferId(),
                    PlayerStateTransferIntentStore.STATE_READY,
                    PlayerStateTransferIntentStore.STATE_COMMITTED,
                    null,
                    450L,
                    null
            ));

            assertTrue(PlayerStateTransferIntentStore.updateState(
                    connection,
                    PLUGIN_KEY,
                    STATE_KEY,
                    intent.transferId(),
                    PlayerStateTransferIntentStore.STATE_REQUESTED,
                    PlayerStateTransferIntentStore.STATE_READY,
                    350L,
                    null,
                    null
            ));

            PlayerStateTransferIntent loaded = PlayerStateTransferIntentStore.find(connection, PLUGIN_KEY, STATE_KEY, intent.transferId());
            assertNotNull(loaded);
            assertEquals(PlayerStateTransferIntentStore.STATE_READY, loaded.state());
            assertEquals(Long.valueOf(350L), loaded.preparedAt());
            assertNull(loaded.committedAt());
        }
    }

    @Test
    public void markCommittedOnlyConsumesReadyIntent() throws Exception {
        PlayerStateTransferIntent requested = new PlayerStateTransferIntent(
                PLUGIN_KEY,
                STATE_KEY,
                "00000000-0000-0000-0000-00000000c001",
                UUID.fromString("00000000-0000-0000-0000-000000000781"),
                "server-a",
                "server-b",
                PlayerStateTransferIntentStore.STATE_REQUESTED,
                "token-5",
                300L,
                700L,
                null,
                null,
                null
        );
        PlayerStateTransferIntent ready = new PlayerStateTransferIntent(
                PLUGIN_KEY,
                STATE_KEY,
                "00000000-0000-0000-0000-00000000c002",
                UUID.fromString("00000000-0000-0000-0000-000000000782"),
                "server-a",
                "server-b",
                PlayerStateTransferIntentStore.STATE_READY,
                "token-6",
                300L,
                700L,
                350L,
                null,
                null
        );

        try (Connection connection = DriverManager.getConnection(jdbcUrl)) {
            PlayerStateTransferIntentStore.create(connection, requested);
            PlayerStateTransferIntentStore.create(connection, ready);

            assertTrue(!PlayerStateTransferIntentStore.markCommitted(connection, PLUGIN_KEY, STATE_KEY, requested.transferId(), 450L));
            assertTrue(PlayerStateTransferIntentStore.markCommitted(connection, PLUGIN_KEY, STATE_KEY, ready.transferId(), 450L));

            PlayerStateTransferIntent requestedLoaded = PlayerStateTransferIntentStore.find(connection, PLUGIN_KEY, STATE_KEY, requested.transferId());
            PlayerStateTransferIntent readyLoaded = PlayerStateTransferIntentStore.find(connection, PLUGIN_KEY, STATE_KEY, ready.transferId());
            assertNotNull(requestedLoaded);
            assertNotNull(readyLoaded);
            assertEquals(PlayerStateTransferIntentStore.STATE_REQUESTED, requestedLoaded.state());
            assertEquals(PlayerStateTransferIntentStore.STATE_COMMITTED, readyLoaded.state());
            assertEquals(Long.valueOf(450L), readyLoaded.committedAt());
        }
    }

    @Test
    public void markExpiredDoesNotDeleteIntentRows() throws Exception {
        PlayerStateTransferIntent expired = new PlayerStateTransferIntent(
                PLUGIN_KEY,
                STATE_KEY,
                "00000000-0000-0000-0000-00000000bad1",
                UUID.fromString("00000000-0000-0000-0000-000000000779"),
                "server-a",
                "server-b",
                PlayerStateTransferIntentStore.STATE_REQUESTED,
                "token-3",
                300L,
                400L,
                null,
                null,
                null
        );
        PlayerStateTransferIntent committed = new PlayerStateTransferIntent(
                PLUGIN_KEY,
                STATE_KEY,
                "00000000-0000-0000-0000-00000000bad2",
                UUID.fromString("00000000-0000-0000-0000-000000000780"),
                "server-a",
                "server-b",
                PlayerStateTransferIntentStore.STATE_COMMITTED,
                "token-4",
                300L,
                400L,
                350L,
                360L,
                null
        );

        try (Connection connection = DriverManager.getConnection(jdbcUrl)) {
            PlayerStateTransferIntentStore.create(connection, expired);
            PlayerStateTransferIntentStore.create(connection, committed);

            assertEquals(1, PlayerStateTransferIntentStore.markExpired(connection, 401L));

            PlayerStateTransferIntent expiredLoaded = PlayerStateTransferIntentStore.find(connection, PLUGIN_KEY, STATE_KEY, expired.transferId());
            PlayerStateTransferIntent committedLoaded = PlayerStateTransferIntentStore.find(connection, PLUGIN_KEY, STATE_KEY, committed.transferId());
            assertNotNull(expiredLoaded);
            assertNotNull(committedLoaded);
            assertEquals(PlayerStateTransferIntentStore.STATE_EXPIRED, expiredLoaded.state());
            assertEquals(PlayerStateTransferIntentStore.ERROR_DEADLINE_EXPIRED, expiredLoaded.errorCode());
            assertEquals(PlayerStateTransferIntentStore.STATE_COMMITTED, committedLoaded.state());
        }
    }

    @Test
    public void oldTransferIntentTableIsMigratedForScopedRows() throws Exception {
        String oldJdbcUrl = "jdbc:h2:mem:playerstate-transfer-old-" + System.nanoTime() + ";MODE=MySQL;DB_CLOSE_DELAY=-1";
        try (Connection connection = DriverManager.getConnection(oldJdbcUrl);
             Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE lmcore_player_state_transfer (" +
                    "transfer_id VARCHAR(36) NOT NULL," +
                    "player_uuid VARCHAR(36) NOT NULL," +
                    "source_server_id VARCHAR(64) NOT NULL," +
                    "target_server_id VARCHAR(64) NOT NULL," +
                    "state VARCHAR(24) NOT NULL," +
                    "fencing_token VARCHAR(64) NOT NULL," +
                    "requested_at BIGINT NOT NULL," +
                    "deadline_at BIGINT NOT NULL," +
                    "prepared_at BIGINT," +
                    "committed_at BIGINT," +
                    "error_code VARCHAR(64)," +
                    "PRIMARY KEY (transfer_id))");
            PlayerStateTransferIntentStore.ensureTable(statement);
        }

        try (Connection connection = DriverManager.getConnection(oldJdbcUrl)) {
            PlayerStateTransferIntentStore.create(connection, new PlayerStateTransferIntent(
                    PLUGIN_KEY,
                    STATE_KEY,
                    "00000000-0000-0000-0000-00000000dd01",
                    UUID.fromString("00000000-0000-0000-0000-000000000783"),
                    "server-a",
                    "server-b",
                    PlayerStateTransferIntentStore.STATE_REQUESTED,
                    "token-a",
                    100L,
                    500L,
                    null,
                    null,
                    null
            ));
            PlayerStateTransferIntentStore.create(connection, new PlayerStateTransferIntent(
                    PLUGIN_KEY,
                    "skill-title-levels",
                    "00000000-0000-0000-0000-00000000dd01",
                    UUID.fromString("00000000-0000-0000-0000-000000000783"),
                    "server-a",
                    "server-b",
                    PlayerStateTransferIntentStore.STATE_REQUESTED,
                    "token-b",
                    100L,
                    500L,
                    null,
                    null,
                    null
            ));

            assertNotNull(PlayerStateTransferIntentStore.find(
                    connection,
                    PLUGIN_KEY,
                    STATE_KEY,
                    "00000000-0000-0000-0000-00000000dd01"
            ));
            assertNotNull(PlayerStateTransferIntentStore.find(
                    connection,
                    PLUGIN_KEY,
                    "skill-title-levels",
                    "00000000-0000-0000-0000-00000000dd01"
            ));
        }
    }
}
