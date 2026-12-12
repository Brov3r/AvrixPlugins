package com.avrix.api.lua.script;

import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.EventManager;
import com.avrix.api.events.SubscribeEvent;
import com.avrix.api.scheduler.SchedulerRuntime;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import se.krka.kahlua.converter.KahluaConverterManager;
import se.krka.kahlua.integration.LuaCaller;
import se.krka.kahlua.j2se.J2SEPlatform;
import se.krka.kahlua.vm.JavaFunction;
import se.krka.kahlua.vm.KahluaTable;
import se.krka.kahlua.vm.KahluaThread;
import zombie.Lua.KahluaNumberConverter;
import zombie.Lua.LuaManager;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;

class LuaScriptLoadsFinishedTest {

    private final List<Notice> notices = new ArrayList<>();
    private Consumer<Notice> onNotice = ignored -> { };
    private J2SEPlatform previousPlatform;
    private KahluaTable previousEnvironment;
    private KahluaThread previousThread;
    private LuaCaller previousCaller;

    @BeforeEach
    void setUp() {
        previousPlatform = LuaManager.platform;
        previousEnvironment = LuaManager.env;
        previousThread = LuaManager.thread;
        previousCaller = LuaManager.caller;
        LuaScriptLoader.unregisterAll();
        replaceLuaState();
        EventManager.register(this);
    }

    @AfterEach
    void tearDown() {
        EventManager.unregister(this);
        LuaScriptLoader.unregisterAll();
        LuaManager.platform = previousPlatform;
        LuaManager.env = previousEnvironment;
        LuaManager.thread = previousThread;
        LuaManager.caller = previousCaller;
    }

    @Test
    void reportsCompletedRequestsOncePerEnvironment(@TempDir Path directory) throws IOException {
        Files.writeString(directory.resolve("warm.lua"), "Warm = (Warm or 0) + 1; return Warm");
        Files.writeString(directory.resolve("good.lua"), "Good = true");
        Path group = Files.createDirectory(directory.resolve("group"));
        Files.writeString(group.resolve("a.lua"), "GroupA = true");
        Files.writeString(group.resolve("b.lua"), "missing()");
        Files.writeString(group.resolve("c.lua"), "GroupC = true");
        LuaScriptSource source = LuaScriptLoader.addSource(LuaScriptSource.directory(directory));
        LuaScriptEnvironment isolated = LuaScriptLoader.createEnvironment("isolated", LuaEnvironmentPolicy.isolated());

        assertThat(LuaScriptLoader.tryRequire("warm")).isPresent();
        LuaScriptLoader.load(source, "warm");
        LuaScriptLoader.load(source, "warm");
        LuaScriptLoader.loadAll("missing", "good");
        LuaScriptLoader.loadGroup(source, "group");
        LuaScriptLoader.loadGroup(source, "empty");
        LuaScriptLoader.loadGroupFromJar(directory.resolve("missing.jar"), "lua");
        LuaScriptLoader.loadAll(isolated, "warm", "good");
        assertThat(notices).isEmpty();

        LuaScriptLoader.onGameBoot();
        LuaScriptLoader.drainLate();

        assertThat(notices).hasSize(2);
        long generation = notices.getFirst().generation();
        assertThat(notices).containsExactly(
                new Notice(generation, "shared", 1, 3, Thread.currentThread(), false),
                new Notice(generation, "isolated", 1, 0, Thread.currentThread(), false));
        assertThat(LuaManager.env.rawget("Warm")).isEqualTo(1.0);
        assertThat(LuaManager.env.rawget("Good")).isEqualTo(true);
        assertThat(LuaManager.env.rawget("GroupA")).isEqualTo(true);
        assertThat(LuaManager.env.rawget("GroupC")).isEqualTo(true);
        assertThat(isolated.luaEnvironment().rawget("Warm")).isEqualTo(1.0);
        assertThat(isolated.luaEnvironment().rawget("Good")).isEqualTo(true);

        LuaScriptLoader.load("warm");
        assertThat(notices).hasSize(3);
        assertThat(notices.getLast()).isEqualTo(new Notice(generation, "shared", 1, 0,
                Thread.currentThread(), false));
        assertThat(LuaManager.env.rawget("Warm")).isEqualTo(1.0);
    }

    @Test
    void skipsCancelledEmptyAndDuplicateRequests(@TempDir Path directory) throws IOException {
        Path group = Files.createDirectory(directory.resolve("group"));
        Files.writeString(group.resolve("a.lua"), "Started = cancelSource()");
        Files.writeString(group.resolve("b.lua"), "MustNotRun = true");
        LuaScriptSource selfCancelling = LuaScriptSource.directory(group);
        LuaManager.env.rawset("cancelSource", (JavaFunction) (frame, arguments) -> {
            frame.push(LuaScriptLoader.removeSource(selfCancelling));
            return 1;
        });

        Files.writeString(directory.resolve("queued.lua"), "MustNotRun = true");
        LuaScriptSource cancelledBeforeBoot = LuaScriptSource.directory(directory);
        LuaScriptLoader.load(cancelledBeforeBoot, "queued");
        assertThat(LuaScriptLoader.removeSource(cancelledBeforeBoot)).isTrue();
        LuaScriptLoader.loadGroup(selfCancelling, "");
        LuaScriptLoader.loadGroup(cancelledBeforeBoot, "empty");

        LuaScriptLoader.onGameBoot();
        LuaScriptLoader.loadGroup(cancelledBeforeBoot, "empty");
        LuaScriptLoader.drainLate();
        assertThat(notices).isEmpty();
        assertThat(LuaManager.env.rawget("Started")).isEqualTo(true);
        assertThat(LuaManager.env.rawget("MustNotRun")).isNull();
    }

    @Test
    void processesWorkerRequestsOnTheScheduledTickWithoutRepeatingThem(@TempDir Path directory) throws Exception {
        Files.writeString(directory.resolve("once.lua"), "Once = (Once or 0) + 1");
        Files.writeString(directory.resolve("next.lua"), "Next = true");
        LuaScriptSource source = LuaScriptLoader.addSource(LuaScriptSource.directory(directory));
        LuaScriptLoader.onGameBoot();

        onWorker(() -> {
            LuaScriptLoader.load(source, "once");
            LuaScriptLoader.load(source, "once");
            LuaScriptLoader.load(source, "next");
        });
        assertThat(notices).isEmpty();
        assertThat(LuaManager.env.rawget("Once")).isNull();

        SchedulerRuntime.gameTick();
        assertThat(notices).singleElement().satisfies(notice -> {
            assertThat(notice.succeeded()).isEqualTo(2);
            assertThat(notice.failed()).isZero();
            assertThat(notice.thread()).isSameAs(Thread.currentThread());
            assertThat(notice.loaderLocked()).isFalse();
        });
        assertThat(LuaManager.env.rawget("Once")).isEqualTo(1.0);
        assertThat(LuaManager.env.rawget("Next")).isEqualTo(true);

        LuaScriptLoader.drainLate();
        SchedulerRuntime.gameTick();
        assertThat(notices).hasSize(1);
    }

    @Test
    void leavesScheduledWorkPendingWhenTheTickDoesNotOwnLua(@TempDir Path directory) throws Exception {
        Files.writeString(directory.resolve("late.lua"), "Late = true");
        LuaScriptLoader.onGameBoot();
        onWorker(() -> LuaScriptLoader.load(directory.resolve("late.lua")));
        LuaManager.thread.debugOwnerThread = Thread.ofPlatform().unstarted(() -> { });

        SchedulerRuntime.gameTick();
        assertThat(notices).isEmpty();
        assertThat(LuaManager.env.rawget("Late")).isNull();

        LuaManager.thread.debugOwnerThread = Thread.currentThread();
        LuaScriptLoader.drainLate();
        assertThat(notices).singleElement().satisfies(notice -> {
            assertThat(notice.thread()).isSameAs(Thread.currentThread());
            assertThat(notice.succeeded()).isEqualTo(1);
        });
    }

    @Test
    void waitsForTheNewVmsBootWhenAResetOvertakesAScheduledLoad(@TempDir Path directory) throws Exception {
        Files.writeString(directory.resolve("late.lua"), "Late = (Late or 0) + 1");
        LuaScriptLoader.onGameBoot();
        onWorker(() -> LuaScriptLoader.load(directory.resolve("late.lua")));
        replaceLuaState();

        SchedulerRuntime.gameTick();
        LuaScriptLoader.drainLate();
        assertThat(notices).isEmpty();
        assertThat(LuaManager.env.rawget("Late")).isNull();

        LuaScriptLoader.onGameBoot();
        SchedulerRuntime.gameTick();
        assertThat(notices).singleElement().satisfies(notice -> assertThat(notice.succeeded()).isEqualTo(1));
        assertThat(LuaManager.env.rawget("Late")).isEqualTo(1.0);
    }

    @Test
    void defersLoadsRequestedByANotificationListener(@TempDir Path directory) throws IOException {
        Files.writeString(directory.resolve("first.lua"), "First = true");
        Files.writeString(directory.resolve("next.lua"), "Next = (Next or 0) + 1");
        LuaScriptSource source = LuaScriptSource.directory(directory);
        onNotice = notice -> {
            if (notices.size() == 1) {
                LuaScriptLoader.load(source, "next");
                LuaScriptLoader.applyPending();
            }
        };
        LuaScriptLoader.load(source, "first");
        LuaScriptLoader.onGameBoot();

        assertThat(notices).singleElement().satisfies(notice -> {
            assertThat(notice.succeeded()).isEqualTo(1);
            assertThat(notice.failed()).isZero();
            assertThat(notice.loaderLocked()).isFalse();
        });
        assertThat(LuaManager.env.rawget("Next")).isNull();

        SchedulerRuntime.gameTick();
        SchedulerRuntime.gameTick();
        assertThat(notices).containsExactly(notices.getFirst(), notices.getFirst());
        assertThat(LuaManager.env.rawget("Next")).isEqualTo(1.0);
    }

    @Test
    void enqueuesFromRequireWithoutPublishingUnderTheLoaderLock(@TempDir Path directory) throws IOException {
        Files.writeString(directory.resolve("main.lua"), "enqueue(); return 'main'");
        Files.writeString(directory.resolve("late.lua"), "Late = true");
        LuaScriptSource source = LuaScriptLoader.addSource(LuaScriptSource.directory(directory));
        LuaManager.env.rawset("enqueue", (JavaFunction) (frame, arguments) -> {
            LuaScriptLoader.load(source, "late");
            LuaScriptLoader.applyPending();
            return 0;
        });
        LuaScriptLoader.onGameBoot();

        assertThat(LuaScriptLoader.tryRequire("main")).isPresent();
        assertThat(notices).isEmpty();
        assertThat(LuaManager.env.rawget("Late")).isNull();

        SchedulerRuntime.gameTick();
        assertThat(notices).singleElement().satisfies(notice -> {
            assertThat(notice.loaderLocked()).isFalse();
            assertThat(notice.succeeded()).isEqualTo(1);
        });
        assertThat(LuaManager.env.rawget("Late")).isEqualTo(true);
    }

    @Test
    void dropsRemainingNoticesWhenALuaResetOccursDuringPublication(@TempDir Path directory) throws IOException {
        Files.writeString(directory.resolve("main.lua"), "Calls = (Calls or 0) + 1");
        LuaScriptSource source = LuaScriptSource.directory(directory);
        LuaScriptEnvironment isolated = LuaScriptLoader.createEnvironment("isolated", LuaEnvironmentPolicy.isolated());
        LuaScriptLoader.load(source, "main");
        LuaScriptLoader.load(isolated, source, "main");
        onNotice = notice -> {
            if (notices.size() == 1) {
                replaceLuaState();
            }
        };

        LuaScriptLoader.onGameBoot();
        SchedulerRuntime.gameTick();
        assertThat(notices).singleElement().satisfies(notice -> assertThat(notice.environment()).isEqualTo("shared"));
        long previousGeneration = notices.getFirst().generation();
        assertThat(LuaManager.env.rawget("Calls")).isNull();

        LuaScriptLoader.onGameBoot();
        LuaScriptLoader.drainLate();
        assertThat(notices).hasSize(3);
        long currentGeneration = notices.get(1).generation();
        assertThat(currentGeneration).isGreaterThan(previousGeneration);
        assertThat(notices.subList(1, 3)).containsExactly(
                new Notice(currentGeneration, "shared", 1, 0, Thread.currentThread(), false),
                new Notice(currentGeneration, "isolated", 1, 0, Thread.currentThread(), false));
        assertThat(LuaManager.env.rawget("Calls")).isEqualTo(1.0);
        assertThat(isolated.luaEnvironment().rawget("Calls")).isEqualTo(1.0);
    }

    @SubscribeEvent(AvrixEvents.LUA_SCRIPT_LOADS_FINISHED)
    void onLoadsFinished(long generation, String environment, int succeeded, int failed) {
        Notice notice = new Notice(generation, environment, succeeded, failed,
                Thread.currentThread(), Thread.holdsLock(LuaScriptLoader.LOCK));
        notices.add(notice);
        onNotice.accept(notice);
    }

    private void replaceLuaState() {
        J2SEPlatform platform = new J2SEPlatform();
        KahluaTable environment = platform.newTable();
        KahluaConverterManager converters = new KahluaConverterManager();
        KahluaNumberConverter.install(converters);
        LuaManager.platform = platform;
        LuaManager.env = environment;
        LuaManager.thread = new KahluaThread(platform, environment);
        LuaManager.thread.debugOwnerThread = Thread.currentThread();
        LuaManager.caller = new LuaCaller(converters);
        LuaScriptLoader.onLuaEnvironmentCreated();
        LuaScriptLoader.onLuaEnvironmentReady();
    }

    private static void onWorker(Runnable action) throws Exception {
        FutureTask<Void> result = new FutureTask<>(action, null);
        Thread.ofPlatform().daemon().start(result);
        result.get(5, TimeUnit.SECONDS);
    }

    private record Notice(long generation, String environment, int succeeded, int failed, Thread thread,
                          boolean loaderLocked) {
    }
}
