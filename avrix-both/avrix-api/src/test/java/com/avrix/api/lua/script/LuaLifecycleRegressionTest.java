package com.avrix.api.lua.script;

import com.avrix.api.lua.LuaExposer;
import com.avrix.api.lua.LuaRegistration;
import com.avrix.api.mixins.common.LuaManagerMixin;
import com.avrix.api.scheduler.SchedulerRuntime;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import se.krka.kahlua.converter.KahluaConverterManager;
import se.krka.kahlua.integration.LuaCaller;
import se.krka.kahlua.integration.LuaReturn;
import se.krka.kahlua.j2se.J2SEPlatform;
import se.krka.kahlua.luaj.compiler.LuaCompiler;
import se.krka.kahlua.vm.JavaFunction;
import se.krka.kahlua.vm.KahluaTable;
import se.krka.kahlua.vm.KahluaThread;
import se.krka.kahlua.vm.LuaClosure;
import zombie.Lua.KahluaNumberConverter;
import zombie.Lua.LuaManager;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.assertj.core.api.Assertions.assertThat;

class LuaLifecycleRegressionTest {

    private J2SEPlatform previousPlatform;
    private KahluaTable previousEnvironment;
    private LuaManager.Exposer previousExposer;
    private KahluaThread previousThread;
    private KahluaConverterManager previousConverterManager;
    private LuaCaller previousCaller;

    @BeforeEach
    void setUp() {
        previousPlatform = LuaManager.platform;
        previousEnvironment = LuaManager.env;
        previousExposer = LuaManager.exposer;
        previousThread = LuaManager.thread;
        previousConverterManager = LuaManager.converterManager;
        previousCaller = LuaManager.caller;

        LuaExposer.unregisterAll();
        LuaScriptLoader.unregisterAll();
        replaceLuaState();
    }

    @AfterEach
    void tearDown() {
        LuaManager.thread.debugOwnerThread = Thread.currentThread();
        LuaExposer.unregisterAll();
        LuaScriptLoader.unregisterAll();
        SchedulerRuntime.gameTick();

        LuaManager.platform = previousPlatform;
        LuaManager.env = previousEnvironment;
        LuaManager.exposer = previousExposer;
        LuaManager.thread = previousThread;
        LuaManager.converterManager = previousConverterManager;
        LuaManager.caller = previousCaller;
    }

    @Test
    void appliesWorkerRegistrationsAndRemovalsOnTheNextGameTick() throws Exception {
        LuaRegistration first = onWorker(() -> LuaExposer.exposeGlobal("lateApi", Integer.class,
                "toHexString", int.class));

        assertThat(LuaManager.env.rawget("lateApi")).isNull();
        SchedulerRuntime.gameTick();
        Object firstFunction = LuaManager.env.rawget("lateApi");
        assertThat(firstFunction).isNotNull();
        assertThat(runLua(LuaManager.env, "return lateApi(16)").getFirst()).isEqualTo("10");

        boolean removed = onWorker(() -> {
            boolean result = LuaExposer.unregister(first);
            LuaExposer.exposeGlobal("lateApi", Integer.class, "toOctalString", int.class);
            return result;
        });
        assertThat(removed).isTrue();
        assertThat(LuaManager.env.rawget("lateApi")).isSameAs(firstFunction);
        SchedulerRuntime.gameTick();
        assertThat(runLua(LuaManager.env, "return lateApi(16)").getFirst()).isEqualTo("20");

        onWorker(() -> {
            LuaExposer.unregisterAll();
            return null;
        });
        assertThat(LuaManager.env.rawget("lateApi")).isNotNull();
        SchedulerRuntime.gameTick();
        assertThat(LuaManager.env.rawget("lateApi")).isNull();
    }

    @Test
    void defersExposureChangesWhileTheGameTickDoesNotOwnTheLuaVm() throws Exception {
        LuaExposer.exposeGlobal("oldApi", Integer.class, "toHexString", int.class);
        onWorker(() -> {
            LuaExposer.unregisterAll();
            LuaExposer.exposeGlobal("newApi", Integer.class, "toOctalString", int.class);
            return null;
        });

        LuaManager.thread.debugOwnerThread = new Thread();
        SchedulerRuntime.gameTick();
        assertThat(LuaManager.env.rawget("oldApi")).isNotNull();
        assertThat(LuaManager.env.rawget("newApi")).isNull();

        LuaManager.thread.debugOwnerThread = Thread.currentThread();
        LuaExposer.applyPending();
        assertThat(LuaManager.env.rawget("oldApi")).isNull();
        assertThat(runLua(LuaManager.env, "return newApi(16)").getFirst()).isEqualTo("20");
    }

    @Test
    void doesNotCarryQueuedExposureRemovalsIntoTheNewVm() throws Exception {
        LuaRegistration old = LuaExposer.exposeGlobal("oldApi", Integer.class, "toHexString", int.class);
        onWorker(() -> {
            LuaExposer.unregister(old);
            LuaExposer.exposeGlobal("newApi", Integer.class, "toOctalString", int.class);
            return null;
        });

        replaceLuaState();
        LuaManager.env.rawset("oldApi", "owned by the new VM");
        Object newFunction = LuaManager.env.rawget("newApi");
        assertThat(newFunction).isNotNull();
        SchedulerRuntime.gameTick();

        assertThat(LuaManager.env.rawget("oldApi")).isEqualTo("owned by the new VM");
        assertThat(LuaManager.env.rawget("newApi")).isSameAs(newFunction);
    }

    @Test
    void drainsWorkerLoadsOncePerVmAndWaitsForBootAfterReset(@TempDir Path directory) throws Exception {
        Files.writeString(directory.resolve("count.lua"), "Count = (Count or 0) + 1");
        LuaScriptSource source = LuaScriptSource.directory(directory);
        LuaScriptLoader.onGameBoot();
        LuaScriptEnvironment isolated = onWorker(() -> {
            LuaScriptLoader.load(source, "count");
            LuaScriptLoader.load(source, "count");
            return LuaScriptLoader.createEnvironment("late", LuaEnvironmentPolicy.isolated());
        });

        assertThat(LuaManager.env.rawget("Count")).isNull();
        assertThat(isolated.isInitialized()).isFalse();
        LuaScriptLoader.drainLate();
        LuaScriptLoader.drainLate();
        assertThat(LuaManager.env.rawget("Count")).isEqualTo(1.0);
        assertThat(isolated.isInitialized()).isTrue();

        replaceLuaState();
        LuaScriptLoader.drainLate();
        assertThat(LuaManager.env.rawget("Count")).isNull();
        LuaScriptLoader.onGameBoot();
        LuaScriptLoader.drainLate();
        assertThat(LuaManager.env.rawget("Count")).isEqualTo(1.0);
    }

    @Test
    void removingSourcesCancelsTheirRequestsBeforeBootAndAfterReset(@TempDir Path directory) throws IOException {
        Path removedDirectory = Files.createDirectory(directory.resolve("removed"));
        Files.writeString(removedDirectory.resolve("main.lua"), "RemovedDirectory = true");
        LuaScriptSource folder = LuaScriptSource.directory(removedDirectory);
        LuaScriptLoader.load(folder, "main");

        Path archive = directory.resolve("removed.jar");
        try (JarOutputStream jar = new JarOutputStream(Files.newOutputStream(archive))) {
            jar.putNextEntry(new JarEntry("lua/main.lua"));
            jar.write("RemovedJar = true".getBytes(StandardCharsets.UTF_8));
            jar.closeEntry();
        }
        LuaScriptSource jar = LuaScriptSource.jar(archive, "lua");
        LuaScriptLoader.loadGroup(jar, "");

        assertThat(LuaScriptLoader.removeSource(folder)).isTrue();
        assertThat(LuaScriptLoader.removeSource(jar)).isTrue();
        Files.writeString(directory.resolve("kept.lua"), "Kept = true");
        LuaScriptLoader.load(directory.resolve("kept.lua"));

        LuaScriptLoader.onGameBoot();
        assertThat(LuaManager.env.rawget("RemovedDirectory")).isNull();
        assertThat(LuaManager.env.rawget("RemovedJar")).isNull();
        assertThat(LuaManager.env.rawget("Kept")).isEqualTo(true);

        replaceLuaState();
        LuaScriptLoader.onGameBoot();
        assertThat(LuaManager.env.rawget("RemovedDirectory")).isNull();
        assertThat(LuaManager.env.rawget("RemovedJar")).isNull();
        assertThat(LuaManager.env.rawget("Kept")).isEqualTo(true);
    }

    @Test
    void removingASourceFromItsOwnScriptStopsTheRestOfTheGroup(@TempDir Path directory) throws IOException {
        Files.writeString(directory.resolve("a.lua"), "First = removeSource()");
        Files.writeString(directory.resolve("b.lua"), "Second = true");
        LuaScriptSource source = LuaScriptSource.directory(directory);
        LuaManager.env.rawset("removeSource", (JavaFunction) (frame, arguments) -> {
            frame.push(LuaScriptLoader.removeSource(source));
            return 1;
        });

        LuaScriptLoader.loadGroup(source, "");
        LuaScriptLoader.onGameBoot();
        assertThat(LuaManager.env.rawget("First")).isEqualTo(true);
        assertThat(LuaManager.env.rawget("Second")).isNull();
    }

    @Test
    void retainsExecutionErrorsAndDistinguishesThemFromASuccessfulNil(@TempDir Path directory) throws IOException {
        Files.writeString(directory.resolve("broken.lua"), "Calls = (Calls or 0) + 1; missing()");
        Files.writeString(directory.resolve("empty.lua"), "return nil");
        LuaScriptLoader.addSource(LuaScriptSource.directory(directory));

        LuaScriptResult failure = LuaScriptLoader.sharedEnvironment().loadModule("broken");
        assertThat(failure.isSuccess()).isFalse();
        assertThat(LuaScriptLoader.tryRequire("broken")).contains(failure);
        assertThat(LuaManager.env.rawget("Calls")).isEqualTo(1.0);
        assertThat(LuaScriptLoader.sharedEnvironment().loadModule("empty").isSuccess()).isTrue();

        LuaScriptEnvironment isolated = LuaScriptLoader.createEnvironment("errors", LuaEnvironmentPolicy.isolated());
        LuaReturn firstRequire = runLua(isolated.luaEnvironment(), "return require('broken')");
        LuaReturn secondRequire = runLua(isolated.luaEnvironment(), "return require('broken')");
        assertThat(firstRequire.isSuccess()).isFalse();
        assertThat(secondRequire.isSuccess()).isFalse();
        assertThat(secondRequire.getErrorString()).contains("Lua module failed");
        assertThat(isolated.luaEnvironment().rawget("Calls")).isEqualTo(1.0);
        assertThat(runLua(isolated.luaEnvironment(), "return require('empty')").isSuccess()).isTrue();

        Files.writeString(directory.resolve("broken.lua"), "return 'fixed'");
        replaceLuaState();
        LuaScriptResult fixed = LuaScriptLoader.sharedEnvironment().loadModule("broken");
        assertThat(fixed.isSuccess()).isTrue();
        assertThat(fixed.value()).isEqualTo("fixed");
    }

    @Test
    void keepsGlobalOriginsAcrossSharedClientAndServerPasses() throws Exception {
        runLoadPass("shared", false, () -> {
            LuaVisibilityTracker.onRunLua("shared-game.lua", false);
            LuaManager.env.rawset("SharedGame", "shared game");
            LuaVisibilityTracker.onRunLua("nested-mod.lua", true);
            LuaManager.env.rawset("NestedMod", "nested mod");
            LuaVisibilityTracker.onRunLuaEnd();
            LuaManager.env.rawset("AfterRequire", "shared game again");
            LuaVisibilityTracker.onRunLuaEnd();
        });
        runLoadPass("client", true, () -> LuaManager.env.rawset("OutsideLuaFiles", "not a Lua global"));
        runLoadPass("client", false, () -> {
            LuaVisibilityTracker.onRunLua("client-mod.lua", true);
            LuaManager.env.rawset("ClientMod", "client mod");
            LuaVisibilityTracker.onRunLuaEnd();
        });
        runLoadPass("server", false, () -> {
            LuaVisibilityTracker.onRunLua("server-game.lua", false);
            LuaManager.env.rawset("ServerGame", "server game");
            LuaVisibilityTracker.onRunLuaEnd();
        });

        LuaScriptEnvironment gameOnly = LuaScriptLoader.createEnvironment("game",
                LuaEnvironmentPolicy.isolated().toBuilder().includeGameLua(true).build());
        LuaScriptEnvironment modOnly = LuaScriptLoader.createEnvironment("mod",
                LuaEnvironmentPolicy.isolated().toBuilder().includeModLua(true).build());

        String expression = "return SharedGame, AfterRequire, ServerGame, NestedMod, ClientMod, OutsideLuaFiles";
        assertThat(runLua(gameOnly.luaEnvironment(), expression))
                .containsExactly("shared game", "shared game again", "server game", null, null, null);
        assertThat(runLua(modOnly.luaEnvironment(), expression))
                .containsExactly(null, null, null, "nested mod", "client mod", null);
    }

    private void replaceLuaState() {
        J2SEPlatform platform = new J2SEPlatform();
        KahluaTable environment = platform.newTable();
        KahluaConverterManager converters = new KahluaConverterManager();
        KahluaNumberConverter.install(converters);
        LuaManager.platform = platform;
        LuaManager.env = environment;
        LuaManager.converterManager = converters;
        LuaManager.thread = new KahluaThread(platform, environment);
        LuaManager.thread.debugOwnerThread = Thread.currentThread();
        LuaManager.caller = new LuaCaller(converters);
        LuaManager.exposer = new LuaManager.Exposer(converters, platform, environment);

        LuaScriptLoader.onLuaEnvironmentCreated();
        LuaExposer.applyPending();
        LuaScriptLoader.onLuaEnvironmentReady();
    }

    private static LuaReturn runLua(KahluaTable environment, String script) throws IOException {
        LuaClosure closure = LuaCompiler.loadstring(script, "lua-lifecycle-test", environment);
        return LuaManager.caller.protectedCall(LuaManager.thread, closure);
    }

    private static <T> T onWorker(Callable<T> action) throws Exception {
        FutureTask<T> result = new FutureTask<>(action);
        Thread.ofPlatform().daemon().start(result);
        return result.get(5, TimeUnit.SECONDS);
    }

    private static void runLoadPass(String subdirectory, boolean onlyChecksums, Runnable files) throws Exception {
        Method before = LuaManagerMixin.class.getDeclaredMethod(
                "beforeLoadDir", String.class, boolean.class, CallbackInfo.class);
        Method after = LuaManagerMixin.class.getDeclaredMethod(
                "afterLoadDir", String.class, boolean.class, CallbackInfo.class);
        before.setAccessible(true);
        after.setAccessible(true);
        before.invoke(null, subdirectory, onlyChecksums, null);
        files.run();
        after.invoke(null, subdirectory, onlyChecksums, null);
    }
}
