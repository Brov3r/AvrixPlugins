# Local dependencies

Place `projectzomboid.jar` or `projectzomboid-<version>.jar` from your game installation here if your plugin
references game classes directly. These files are used only for compilation.

Gradle resolves Avrix Loader from JitPack. Local Avrix Loader JARs are not added to the classpath.

The game JARs are not shaded into the plugin. The `libs/*.jar` rule in `.gitignore` keeps them local.
