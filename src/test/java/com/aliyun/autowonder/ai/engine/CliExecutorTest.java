package com.aliyun.autowonder.ai.engine;

import com.aliyun.autowonder.ai.provider.PlatformAiSettings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class CliExecutorTest {

    @Test
    void parseStreamJsonExtractsAssistantText() {
        String streamOutput = """
                {"type":"assistant","message":{"content":[{"type":"text","text":"Hello world"}]}}
                {"type":"result","result":"Hello world","session_id":"sess-abc"}
                """;
        ByteArrayInputStream in = new ByteArrayInputStream(
                streamOutput.getBytes(StandardCharsets.UTF_8));

        CliExecutor.StreamParseResult parsed = CliExecutor.parseStreamOutput(in);

        assertTrue(parsed.getText().contains("Hello world"));
        assertEquals("sess-abc", parsed.getCliSessionId());
    }

    @Test
    void parseStreamJsonEmitsAssistantTextDeltas() {
        String streamOutput = """
                {"type":"assistant","message":{"content":[{"type":"text","text":"Hello "}]}}
                {"type":"assistant","message":{"content":[{"type":"text","text":"world"}]}}
                """;
        ByteArrayInputStream in = new ByteArrayInputStream(
                streamOutput.getBytes(StandardCharsets.UTF_8));
        List<String> deltas = new ArrayList<>();

        CliExecutor.StreamParseResult parsed = CliExecutor.parseStreamOutput(in, deltas::add);

        assertEquals("Hello world", parsed.getText());
        assertEquals(List.of("Hello ", "world"), deltas);
    }

    @Test
    void parseStreamJsonExtractsJsonBlock() {
        String streamOutput = "{\"type\":\"assistant\",\"message\":{\"content\":[{\"type\":\"text\",\"text\":\"Here is the result:\\n```json\\n{\\\"purpose\\\":\\\"test\\\"}\\n```\"}]}}\n" +
                "{\"type\":\"result\",\"result\":\"Here is the result:\\n```json\\n{\\\"purpose\\\":\\\"test\\\"}\\n```\",\"session_id\":\"sess-xyz\"}\n";
        ByteArrayInputStream in = new ByteArrayInputStream(
                streamOutput.getBytes(StandardCharsets.UTF_8));

        CliExecutor.StreamParseResult parsed = CliExecutor.parseStreamOutput(in);

        assertNotNull(parsed.getExtractedJson());
        assertTrue(parsed.getExtractedJson().contains("purpose"));
    }

    @Test
    void parseStreamJsonExtractsFirstJsonObjectFromSurroundingText() {
        String streamOutput = """
                {"type":"assistant","message":{"content":[{"type":"text","text":"好的，下面是 JSON：\\n{\\\"name\\\":\\\"Autowonder 研发工作流\\\",\\\"steps\\\":[{\\\"order\\\":1,\\\"name\\\":\\\"需求满足性分析\\\",\\\"instructionMd\\\":\\\"判断上下文是否足够。\\\"}]}\\n不要写文件。"}]}}
                {"type":"result","result":"done","session_id":"sess-json-text"}
                """;
        ByteArrayInputStream in = new ByteArrayInputStream(
                streamOutput.getBytes(StandardCharsets.UTF_8));

        CliExecutor.StreamParseResult parsed = CliExecutor.parseStreamOutput(in);

        assertNotNull(parsed.getExtractedJson());
        assertTrue(parsed.getExtractedJson().startsWith("{\"name\""));
        assertTrue(parsed.getExtractedJson().contains("需求满足性分析"));
    }

    @Test
    void defaultBuildCommandDoesNotLaunchShell(@TempDir Path workDir) {
        CliExecutor executor = new CliExecutor("/usr/local/bin/claude", 300);
        List<String> cmd = executor.buildCommand("test prompt", null, workDir.toString(),
                "Read,Grep", "You are a scanner.");

        assertEquals("/usr/local/bin/claude", cmd.get(0));
        assertFalse(cmd.contains("/bin/bash"));
        assertTrue(cmd.contains("--output-format"));
        assertTrue(cmd.contains("stream-json"));
        assertTrue(cmd.contains("--verbose"));
        assertTrue(cmd.contains("--allowedTools"));
        assertTrue(cmd.contains("Read,Grep"));
        assertTrue(cmd.contains("-p"));
    }

    @Test
    void shellLaunchModeStillEscapesArguments(@TempDir Path workDir) {
        CliExecutor executor = new CliExecutor("claude", 300, "shell", "/bin/bash");
        List<String> cmd = executor.buildCommand("用户说 'hello'", null, workDir.toString(),
                null, "只输出 'JSON'");

        assertEquals("/bin/bash", cmd.get(0));
        assertEquals("-c", cmd.get(1));
        assertTrue(cmd.get(2).contains("'用户说 '\\''hello'\\'''"));
        assertTrue(cmd.get(2).contains("'只输出 '\\''JSON'\\'''"));
    }

    @Test
    void buildCommandIncludesResumeForMultiTurn(@TempDir Path workDir) {
        CliExecutor executor = new CliExecutor("/usr/local/bin/claude", 300);
        List<String> cmd = executor.buildCommand("follow up", "sess-abc", workDir.toString(),
                null, null);

        assertTrue(cmd.contains("--resume"));
        assertTrue(cmd.contains("sess-abc"));
    }

    @Test
    void directLaunchModePassesArgumentsWithoutShellQuoting(@TempDir Path workDir) {
        CliExecutor executor = new CliExecutor("claude", 300);
        List<String> cmd = executor.buildCommand("用户说 'hello'", null, workDir.toString(),
                null, "只输出 'JSON'");

        assertEquals("claude", cmd.get(0));
        assertTrue(cmd.contains("用户说 'hello'"));
        assertTrue(cmd.contains("只输出 'JSON'"));
    }

    @Test
    void parseStreamJsonExtractsResultUsageIncludingCacheTokens() {
        String streamOutput = """
                {"type":"assistant","message":{"content":[{"type":"text","text":"ok"}],"usage":{"input_tokens":10,"output_tokens":5}}}
                {"type":"result","result":"ok","session_id":"sess-u","usage":{"input_tokens":100,"cache_creation_input_tokens":20,"cache_read_input_tokens":30,"output_tokens":45}}
                """;
        CliExecutor.StreamParseResult parsed = CliExecutor.parseStreamOutput(
                new ByteArrayInputStream(streamOutput.getBytes(StandardCharsets.UTF_8)));

        assertEquals(150L, parsed.getInputTokens());
        assertEquals(45L, parsed.getOutputTokens());
    }

    @Test
    void parseStreamJsonFallsBackToAssistantUsageWhenResultUsageAbsent() {
        String streamOutput = """
                {"type":"assistant","message":{"content":[{"type":"text","text":"a"}],"usage":{"input_tokens":10,"cache_read_input_tokens":5,"output_tokens":3}}}
                {"type":"assistant","message":{"content":[{"type":"text","text":"b"}],"usage":{"input_tokens":20,"cache_creation_input_tokens":2,"output_tokens":7}}}
                {"type":"result","result":"ab","session_id":"sess-fallback"}
                """;
        CliExecutor.StreamParseResult parsed = CliExecutor.parseStreamOutput(
                new ByteArrayInputStream(streamOutput.getBytes(StandardCharsets.UTF_8)));

        assertEquals(37L, parsed.getInputTokens());
        assertEquals(10L, parsed.getOutputTokens());
    }

    @Test
    void configureEnvironmentClearsConflictingAuthVarAndInjectsModelAliases() {
        Map<String, String> env = new HashMap<>();
        env.put("ANTHROPIC_AUTH_TOKEN", "old-token");
        CliExecutor.configureEnvironment(env, new PlatformAiSettings(
                "anthropic", "anthropic", "https://api.anthropic.com", "claude-sonnet-4-5",
                "api_key", "sk-ant-123", 120), "/tmp/work");

        assertEquals("sk-ant-123", env.get("ANTHROPIC_API_KEY"));
        assertFalse(env.containsKey("ANTHROPIC_AUTH_TOKEN"));
        assertEquals("https://api.anthropic.com", env.get("ANTHROPIC_BASE_URL"));
        assertEquals("claude-sonnet-4-5", env.get("ANTHROPIC_MODEL"));
        assertEquals("claude-sonnet-4-5", env.get("ANTHROPIC_DEFAULT_SONNET_MODEL"));
        assertEquals("claude-sonnet-4-5", env.get("ANTHROPIC_DEFAULT_OPUS_MODEL"));
        assertEquals("claude-sonnet-4-5", env.get("ANTHROPIC_DEFAULT_HAIKU_MODEL"));
        assertEquals("claude-sonnet-4-5", env.get("ANTHROPIC_SMALL_FAST_MODEL"));
        assertEquals("/tmp/work", env.get("HOME"));

        CliExecutor.configureEnvironment(env, new PlatformAiSettings(
                "minimax_cn", "anthropic", "https://api.minimaxi.com/anthropic", "MiniMax-M2.7",
                "auth_token", "sk-cp-xyz", 300), "/tmp/work2");

        assertEquals("sk-cp-xyz", env.get("ANTHROPIC_AUTH_TOKEN"));
        assertFalse(env.containsKey("ANTHROPIC_API_KEY"));
        assertEquals("MiniMax-M2.7", env.get("ANTHROPIC_MODEL"));
    }
}
