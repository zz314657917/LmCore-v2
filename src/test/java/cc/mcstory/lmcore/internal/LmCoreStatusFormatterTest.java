package cc.mcstory.lmcore.internal;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;

public final class LmCoreStatusFormatterTest {
    @Test
    public void shouldFormatSectionsWithChineseDescriptions() {
        List<String> lines = LmCoreStatusFormatter.lines(Arrays.asList(
                LmCoreStatusFormatter.section(
                        "服务器标识",
                        "当前服唯一标识，用于跨服识别",
                        Arrays.asList(
                                "当前服务器: lobby / 大厅服",
                                "详细状态: source=config, bridge-enabled=false"
                        )
                ),
                LmCoreStatusFormatter.section(
                        "数据库",
                        "默认库和按插件拆分的连接状态",
                        Arrays.asList("默认库: enabled, jdbc=mysql")
                )
        ));

        assertEquals("&bLmCore &7状态总览", lines.get(0));
        assertEquals("&8以下详细状态保留原始键名，便于直接对照配置和排错。", lines.get(1));
        assertEquals("&8- &b服务器标识 &7当前服唯一标识，用于跨服识别", lines.get(2));
        assertEquals("&7  当前服务器: &flobby / 大厅服", lines.get(3));
        assertEquals("&7  详细状态: &fsource=config, bridge-enabled=false", lines.get(4));
        assertEquals("&8- &b数据库 &7默认库和按插件拆分的连接状态", lines.get(5));
        assertEquals("&7  默认库: &fenabled, jdbc=mysql", lines.get(6));
    }
}
