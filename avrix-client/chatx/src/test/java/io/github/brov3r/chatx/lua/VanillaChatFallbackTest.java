package io.github.brov3r.chatx.lua;

import org.junit.jupiter.api.Test;
import se.krka.kahlua.j2se.J2SEPlatform;
import se.krka.kahlua.luaj.compiler.LuaCompiler;
import se.krka.kahlua.stdlib.BaseLib;
import se.krka.kahlua.vm.KahluaTable;
import se.krka.kahlua.vm.KahluaThread;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/** Verifies that the vanilla chat is suspended only while ChatX is ready and restored exactly once. */
class VanillaChatFallbackTest {
    private static final String FIXTURE = """
            client = true
            ready = false
            function isClient() return client end
            function ChatXIsReady() return ready end
            ISChat = { instance = { visible = true } }
            function ISChat.instance:setVisible(value) self.visible = value end
            function ISChat.instance:isVisible() return self.visible end
            local function originalCreateChat() end
            local function vanillaToggle() end
            local function originalKeyKeep() end
            local function originalSwitchStream() end
            ISChat.createChat = originalCreateChat
            ISChat.onToggleChatBox = vanillaToggle
            ISChat.onKeyKeepPressed = originalKeyKeep
            ISChat.onSwitchStream = originalSwitchStream
            originalToggle = ISChat.onToggleChatBox

            local function event(initial)
                local result = { callback = initial, count = initial and 1 or 0 }
                function result.Add(callback)
                    result.callback, result.count = callback, result.count + 1
                end
                function result.Remove(callback)
                    if result.callback == callback then
                        result.count = result.count - 1
                        if result.count == 0 then result.callback = nil end
                    end
                end
                return result
            end

            Events = {
                OnGameStart = event(nil),
                OnTick = event(nil),
                OnKeyPressed = event(originalToggle),
                OnKeyKeepPressed = event(originalKeyKeep),
                SwitchChatStream = event(originalSwitchStream)
            }
            """;

    @Test
    void vanillaChatReturnsExactlyOnceWhenReadinessIsLost() throws IOException {
        try (PrintStream out = new PrintStream(OutputStream.nullOutputStream())) {
            J2SEPlatform platform = J2SEPlatform.getInstance();
            KahluaTable env = platform.newTable();
            BaseLib.register(env);
            env.rawset("_G", env);
            KahluaThread vm = new KahluaThread(out, platform, env);
            vm.debugOwnerThread = Thread.currentThread();

            runLua(vm, env, FIXTURE);
            runLua(vm, env, readResource("/lua/chatx/disable_vanilla_chat.lua"));

            assertThat(runLua(vm, env, "Events.OnGameStart.callback();"
                    + " return ISChat.instance.visible, Events.OnKeyPressed.count,"
                    + " ISChat.onToggleChatBox == originalToggle"))
                    .containsExactly(true, true, 1.0, true);

            assertThat(runLua(vm, env, "ready = true; Events.OnTick.callback(); Events.OnTick.callback();"
                    + " return ISChat.instance.visible, Events.OnKeyPressed.count,"
                    + " Events.OnKeyKeepPressed.count, ISChat.onToggleChatBox == originalToggle"))
                    .containsExactly(true, false, 0.0, 0.0, false);

            assertThat(runLua(vm, env, "ready = false; Events.OnTick.callback(); Events.OnTick.callback();"
                    + " return ISChat.instance.visible, Events.OnKeyPressed.count,"
                    + " Events.OnKeyKeepPressed.count, Events.SwitchChatStream.count,"
                    + " ISChat.onToggleChatBox == originalToggle"))
                    .containsExactly(true, true, 1.0, 1.0, 1.0, true);

            assertThat(runLua(vm, env, "ChatXRestoreVanillaChat(); ChatXRestoreVanillaChat();"
                    + " return Events.OnTick.callback == nil, Events.OnKeyPressed.count,"
                    + " Events.OnKeyPressed.callback == originalToggle"))
                    .containsExactly(true, true, 1.0, true);
        }
    }

    private static Object[] runLua(KahluaThread vm, KahluaTable env, String source) throws IOException {
        Object[] result = vm.pcall(LuaCompiler.loadstring(source, "chatx-test", env), new Object[0]);
        assertThat(result).as("Lua chunk failed:%n%s%n%s", source, result.length > 1 ? result[1] : "no details")
                .startsWith(true);
        return result;
    }

    private static String readResource(String path) throws IOException {
        try (InputStream stream = VanillaChatFallbackTest.class.getResourceAsStream(path)) {
            assertThat(stream).as("classpath resource %s", path).isNotNull();
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
