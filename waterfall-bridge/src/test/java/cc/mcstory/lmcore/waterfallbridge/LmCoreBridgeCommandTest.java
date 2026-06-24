package cc.mcstory.lmcore.waterfallbridge;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public final class LmCoreBridgeCommandTest {
    @Test
    public void parsesConsoleSendCommand() {
        LmCoreBridgeCommand.CommandRequest request = LmCoreBridgeCommand.parse(
                new String[]{"send", "Steve", "survival-2"}
        );

        assertEquals(LmCoreBridgeCommand.Action.SEND_PLAYER, request.action());
        assertEquals("Steve", request.playerName());
        assertEquals("survival-2", request.targetServer());
    }

    @Test
    public void parsesSelfSendCommand() {
        LmCoreBridgeCommand.CommandRequest request = LmCoreBridgeCommand.parse(
                new String[]{"send", "survival-2"}
        );

        assertEquals(LmCoreBridgeCommand.Action.SEND_SELF, request.action());
        assertEquals("survival-2", request.targetServer());
    }

    @Test
    public void parsesServersCommand() {
        LmCoreBridgeCommand.CommandRequest request = LmCoreBridgeCommand.parse(new String[]{"servers"});

        assertEquals(LmCoreBridgeCommand.Action.LIST_SERVERS, request.action());
    }

    @Test
    public void parsesStatusCommand() {
        LmCoreBridgeCommand.CommandRequest request = LmCoreBridgeCommand.parse(new String[]{"status"});

        assertEquals(LmCoreBridgeCommand.Action.STATUS, request.action());
    }

    @Test
    public void parsesHelpForInvalidCommand() {
        LmCoreBridgeCommand.CommandRequest request = LmCoreBridgeCommand.parse(new String[]{"send"});

        assertEquals(LmCoreBridgeCommand.Action.HELP, request.action());
    }
}
