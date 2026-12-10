# Local dependencies

Place the compile-only JARs here before building:

- `projectzomboid.jar` — Project Zomboid game classes from your installation.
- `Avrix-Loader-<version>.jar` — the loader runtime and plugin API from the
  [Avrix releases](https://github.com/Brov3r/Avrix/releases).

The build does not commit or shade these files. The `libs/*.jar` rule in `.gitignore` keeps them local.
