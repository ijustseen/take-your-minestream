# Developing

Shared code and assets live in **`core/`**. Loaders (`fabric` / `forge` / `neoforge`) link it via the `src → ../core` symlink and add their entrypoint + MC overrides under `versions/{mc}/src/`.

Build details: **[BUILD.md](BUILD.md)**.

## Commands

```bash
# JARs per loader (isolated — required because of Loom)
./gradlew buildAndCollectFabric
./gradlew buildAndCollectForge
./gradlew buildAndCollectNeoForge
./gradlew buildAndCollectAll

# Client
./gradlew :fabric:1.21.11:runClient
./gradlew :forge:1.20.1:runClient
./gradlew :neoforge:1.21.1:runClient
```

## Where to Put Code

| What | Where |
|------|-------|
| Chats, filters, UI, rendering, assets | `core/` |
| Fabric / Forge / NeoForge hooks | `core/.../platform/` + entrypoint |
| Breaking API for a specific MC version | `{loader}/versions/{mc}/src/…` |
| Version dependencies | `{loader}/versions/{mc}/gradle.properties` |

## Release Version

1. Update `mod.version` in `gradle.properties`
2. Add a section to `CHANGELOG.md`
3. Run `./gradlew buildAndCollectAll` (or the desired loader)
