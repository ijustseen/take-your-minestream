# Building and Running

## Layout

```
core/                         # shared code + assets (chats, UI, lang, textures)
fabric|forge|neoforge/
  src → ../core               # symlink for Stonecutter
  versions/{mc}/              # version overrides and gradle.properties
  build-*.gradle.kts → ../…   # loader build script
```

- **core** — single source: chat connections, rendering, config, `assets/take-your-stream-chat/`, `pack.mcmeta`, FML `mods.toml`
- **fabric / forge / neoforge** — only the loader entrypoint, ClientHooks, and MC overrides
- Resource namespace / Fabric id: `take-your-stream-chat`
- FML modId: `take_your_stream_chat` (Forge/NeoForge do not accept hyphens)

Fabric Loom and Architectury Loom **cannot** remap in the same Gradle run (`JarManifestService`). Because of that, building JARs is a **separate command per loader** (isolated `-Pmod.loaders=…`).

| Loader | Minecraft Versions |
|--------|--------------------|
| **Fabric** | 1.20.1, 1.21, 1.21.1, 1.21.4, 1.21.8, 1.21.10, 1.21.11, 26.1, 26.2, 26.3, 26.4 |
| **Forge** | 1.20.1 |
| **NeoForge** | 1.21.1 |

Requirements: Java 17 (1.20.1), 21 (1.21.x), 25 (26.x). Gradle 9.8+. The Gradle daemon is pinned to JDK 25 (`gradle/gradle-daemon-jvm.properties`): your shell can run Java 21, but JDK 25 must be installed.

## Building JARs (per loader)

Artifacts → `build/libs/<mod.version>/{fabric,forge,neoforge}/`.

```bash
# Fabric only (all MC versions in the branch)
./gradlew buildAndCollectFabric

# Forge 1.20.1 only
./gradlew buildAndCollectForge

# NeoForge 1.21.1 only
./gradlew buildAndCollectNeoForge

# All three loaders sequentially (three isolated runs)
./gradlew buildAndCollectAll
# alias:
./gradlew buildAndCollect
```

Example:

```
build/libs/2.2.2/
  fabric/tysc-2.2.2+1.21.11.jar
  forge/tysc-2.2.2+1.20.1-forge.jar
  neoforge/tysc-2.2.2+1.21.1-neoforge.jar
```

Single version manually:

```bash
./gradlew -Pmod.loaders=fabric :fabric:1.21.11:collectJars
./gradlew -Pmod.loaders=forge :forge:1.20.1:collectJars
./gradlew -Pmod.loaders=neoforge :neoforge:1.21.1:collectJars
```

## Running the Client

By default, all loaders are included in `settings.gradle.kts` (convenient for IDEs). Run directories: `run/`, `run-forge/`, `run-neoforge/`.

```bash
./gradlew runActive                          # active Stonecutter version (fabric 1.21.11)

./gradlew :fabric:1.20.1:runClient
./gradlew :fabric:1.21.11:runClient
./gradlew :fabric:26.3:runClient
./gradlew :fabric:26.4:runClient

./gradlew :forge:1.20.1:runClient
./gradlew :neoforge:1.21.1:runClient
```

Narrow projects (faster configure):

```bash
./gradlew -Pmod.loaders=fabric :fabric:1.21.11:runClient
./gradlew -Pmod.loaders=forge :forge:1.20.1:runClient
./gradlew -Pmod.loaders=neoforge :neoforge:1.21.1:runClient
```

## Active Stonecutter Version

```bash
./gradlew "Set active project to 1.21.11"
./gradlew "Reset active project"   # → VCS 1.21.8
```

Current default: **1.21.11** (`stonecutter.gradle.kts`).

## Publishing

Each loader in a separate run (Fabric Loom and Architectury Loom cannot coexist in one):

```bash
cp .env.example .env   # MODRINTH_* / CURSEFORGE_*
./gradlew -Pmod.loaders=fabric publishModrinth publishCurseforge
./gradlew -Pmod.loaders=forge publishModrinth publishCurseforge
./gradlew -Pmod.loaders=neoforge publishModrinth publishCurseforge
```

Forge/NeoForge versions receive a loader suffix (`2.2.2+1.20.1-forge`) and a label in the title so they do not collide with Fabric on the same MC version.

`publishMods` is intentionally disabled.

## Forge / NeoForge Notes

- Architectury Loom 1.9, `client` source set, `ClientHooks`
- Userdev: `syncMainResourcesToClient` (lang/textures); no second `META-INF/mods.toml` in client
- `pack.mcmeta` lives in `core/main/resources/`
- Remap JAR only in an isolated run (`buildAndCollectForge` / `NeoForge`)
- When `-Pmod.loaders=forge` / `neoforge` is used, `settings.gradle.kts` loads a **fabric stub** (`build-fabric-stub.gradle.kts`) without Loom as the Stonecutter active/vcs anchor, so the FML version does not become the active tree and compile raw `core/`

## Useful Commands

```bash
./gradlew tasks --group=build
./gradlew :fabric:1.21.11:compileClientJava
./gradlew -Pmod.loaders=forge :forge:1.20.1:clientClasses
./gradlew clean
```
