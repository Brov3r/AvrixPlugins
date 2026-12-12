[Home](../wiki-language.md) > [Documentation](wiki-main.md) > Lua Scripts

## 📜 Lua Scripts

### Load a script from your plugin

Suppose your plugin JAR contains two Lua files:

```text
lua/
  example/
    main.lua
    format.lua
```

In `onInitialize`, register `lua` as a source root and queue the entry script. Here `pluginJar` is
the path to your plugin JAR:

```java
LuaScriptSource source = LuaScriptLoader.addSource(LuaScriptSource.jar(pluginJar, "lua"));
LuaScriptLoader.load(source, "example/main");
```

For development, use `LuaScriptSource.directory(Path.of("plugins", "example", "lua"))` in the
same place. Keep the instance returned by `addSource`: if the source was already registered by ID,
this is the instance the loader uses. JAR entries are read directly, without extraction.

In `main.lua`, use `local format = require("example/format")`. Names are relative to the source root,
not the current file. Use `/` for subdirectories; the `.lua` suffix is optional. Dots do not stand for
slashes, and absolute paths and `..` are not module names. Give your modules a plugin-specific
prefix: `require` checks custom sources in registration order before falling back to the game's search.
This also lets game and mod scripts import your custom modules.

Choose the loading method based on which files should execute:

| What you want to run | Call |
|---|---|
| An entry script that imports its own dependencies | `LuaScriptLoader.load(source, "example/main")` |
| Several named scripts, in the order you provide | `LuaScriptLoader.loadAll("example/config", "example/main")` |
| Every `.lua` file under a source subdirectory, recursively | `LuaScriptLoader.loadGroup(source, "example")` |
| A standalone file from disk or a JAR | `LuaScriptLoader.load(file)` or `LuaScriptLoader.loadFromJar(pluginJar, entry)` |

Group loads sort paths without regard to case. If execution order matters, use an entry script
with explicit `require` calls. The standalone forms use the file's parent as the source root;
register a broader source yourself when several scripts share a common module tree. The shortcuts
`loadGroup(directory)` and `loadGroupFromJar(pluginJar, prefix)` use the given directory as the root.

### Call Java from Lua

If a script only needs one Java operation, expose that method as a global during plugin initialization.
For example, given a public class `Greeting` with a public static `message(String)` method:

```java
LuaRegistration greeting = LuaExposer.exposeGlobal(
        "exampleGreeting", Greeting.class, "message", String.class);
```

Then call it from Lua:

```lua
local message = exampleGreeting("Avery")
print(message)
```

Pass an object instead of `Greeting.class` to bind an instance method. To give Lua a Java object
with several operations, use `exposeClass` and call its constructor and methods as
`MyApi.new(...)` and `api:doWork()`. Use `exposeMethod` if the object is already available in Lua
and only one method needs exposing. `exposeGlobalObject` registers the public methods marked
`@LuaMethod(global = true)` on your object.

Choose distinct Lua names. A name already in use is kept and the conflict is logged. `@HiddenFromLua`
excludes members; classes returned by a Java method need their own exposure if Lua will call their methods.
Registrations are reapplied when the Lua VM is rebuilt. Changes made from a background thread are
applied to the live Lua table when the game thread owns the VM.

### Run Java code when queued loads finish

Requests made at initialization wait for `OnGameBoot`. The game and mod files have loaded by then, and
your scripts can still add Lua callbacks for that boot event. After boot, requests from the Lua thread
can run immediately. Requests from worker threads run when the game can service the Lua queue, including
on an empty dedicated server. Register the listener before calling `load(...)`:

```java
// In onInitialize: EventManager.register(pluginData, this);
@SubscribeEvent(AvrixEvents.LUA_SCRIPT_LOADS_FINISHED)
public void onScriptLoadsFinished(long vmGeneration, String environmentName, int succeeded, int failed) {
    if ("example".equals(environmentName) && failed == 0) {
        // Continue work that depends on the scripts queued for this environment.
    }
}
```

`Avrix_LuaScriptLoadsFinished` is a Java event. The loader sends one notification per environment
with completed requests in the current batch, on the VM's owning thread after it releases the loader lock.
The default environment is `shared`; it can contain requests from other plugins. Use a uniquely named
environment to identify your own batch. A load queued by a listener runs in a later batch.

The counts are **requests**, not files. A `loadAll` or `loadGroup` request counts as one failure if any
file fails; a group whose files could not be listed also counts as one failure. A successful cached result
satisfies a request. Empty groups, duplicate submissions and cancelled requests do not count.
`vmGeneration` changes when Lua state is rebuilt; remaining notifications from the previous generation
are discarded. The event also reports replayed requests after a reset.

If you need the exact result for one module and are already on the Lua thread with an initialized
environment, use `environment.loadModule("example/format")` and inspect `LuaScriptResult.isSuccess()`,
`value()` and `error()`. That call, `require` and the game's own Lua file loading do not emit the batch event.

### Diagnose a script that did not start

- **The module was not found.** Check the source root, the prefix inside the JAR, and the spelling of
  the name. An empty group is not an error and does not send a notification. If you have added a file
  after a lookup missed it, `LuaScriptLoader.invalidate()` clears the resolution cache.
- **The batch reported a failure.** Look for the source ID, file name and environment in the Avrix log.
  A successful file in the same group may already have run. Catch a `require` failure in Lua with
  `local ok, result = pcall(require, "example/format")`; `ok` distinguishes an error from a successful `nil`.
  Execution results, including errors, remain cached for that VM. Clearing resolution lookups does not
  rerun an already executed module. Recursive `require` logs a warning and returns `nil`.
- **A Java function is missing.** Check the exposure name and collisions, whether the VM has applied the
  registration, and the environment's visibility policy. A Java value may be available while methods on
  its returned type still need a separate exposure.

### Choose what your script can see

Use the shared environment when the script must extend game or mod tables. Modify a table in place when
other code already holds references to it: replacing the global leaves existing aliases and derived tables
pointing at the old one. If a mod makes its change in a Lua `OnGameBoot` callback, add your own callback from
your entry script so it runs after the handlers already registered. Avrix does not prevent the original
game or mod file from running, or give access to its local variables.

Use a named isolated environment for plugin code that should keep its globals separate. In this example,
the script receives the standard library and an explicit Java function:

```java
LuaEnvironmentPolicy policy = LuaEnvironmentPolicy.isolated()
        .toBuilder()
        .allowGlobal("exampleGreeting")
        .build();
LuaScriptEnvironment environment = LuaScriptLoader.createEnvironment("example", policy);
LuaScriptLoader.load(environment, source, "example/main");
```

Enable the relevant category if the script needs more: standard Lua libraries, Project Zomboid Java
exposures, Avrix exposures, globals from game files, mod files or custom shared scripts, or unclassified
names. `allowGlobal` grants a specific name even when its category is off; `denyGlobal` takes precedence.
`require` loads custom modules into the current isolated environment. The isolated policy disables the
game fallback by default. With `allowVanillaRequire(true)`, a vanilla module still executes in the shared
environment and its globals are visible only through the configured rules.

This separation is for visibility. Allowed tables and functions are shared by reference, and the policy
is not a security sandbox.

### Send a notification between Java and Lua

Use the event name when [subscribing in Java](wiki-events.md), for example `@SubscribeEvent("OnGameBoot")`.
To send your own event to Lua, first register its name with `LuaEventManager.AddEvent("example:ready")`
after Lua is initialized. Then Lua can subscribe:

```lua
Events["example:ready"].Add(function(message)
    print(tostring(message))
end)
```

From Java, `EventManager.publishToLua("example:ready", "ready")` calls the Lua listeners.
`publishBoth` calls Java listeners first and then Lua, without calling Java twice. Both Lua forwarding
methods support up to eight arguments. Re-register custom Lua event names after the VM is rebuilt.

### Clean up on shutdown

Unregister your Java listener and Lua exposure, remove any isolated environment you created, and call
`LuaScriptLoader.removeSource(source)` for sources your plugin owns. Removing a source closes it and
cancels queued and future replay requests explicitly bound to it; removing an environment cancels its
requests. Neither operation undoes Lua code that already ran. Requests you keep registered are replayed
for the new VM after a reset.
