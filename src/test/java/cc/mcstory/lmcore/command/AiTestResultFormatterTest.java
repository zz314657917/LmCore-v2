package cc.mcstory.lmcore.command;

import cc.mcstory.lmcore.api.AiResponse;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public final class AiTestResultFormatterTest {
    @Test
    public void shouldShowModelAndRawResponseWhenContentIsEmpty() {
        AiResponse response = new AiResponse(
                "",
                "gpt-5.4",
                "{\"id\":\"resp_123\",\"choices\":[{\"message\":{\"content\":null}}]}",
                12,
                3,
                15
        );

        List<String> lines = AiTestResultFormatter.lines(response);

        assertEquals("&eAI 已响应，但正文为空。&7(model=gpt-5.4)", lines.get(0));
        assertTrue(lines.get(1).startsWith("&7- &f原始响应: {\"id\":\"resp_123\""));
    }

    @Test
    public void shouldShowModelWithContentWhenContentExists() {
        AiResponse response = new AiResponse(
                "我是 gpt-5.4",
                "gpt-5.4",
                "{\"id\":\"resp_123\"}",
                12,
                3,
                15
        );

        List<String> lines = AiTestResultFormatter.lines(response);

        assertEquals(1, lines.size());
        assertEquals("&aAI 返回(&7model=gpt-5.4&a): &f我是 gpt-5.4", lines.get(0));
    }
}
