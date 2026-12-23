# Contributing to SkyblockOverhaul

Thanks for your interest in contributing! This document will help you get started with development.

## Prerequisites

- **JDK 27** (the CI builds with Oracle JDK 27)
- **Gradle** (included via Gradle Wrapper)
- **IntelliJ IDEA** (recommended) with Kotlin plugin
- **Git**

## Getting Started

### 1. Clone the Repository

```bash
git clone https://github.com/SkyblockOverhaul/SBO.git
cd SBO
```

### 2. Open in IntelliJ IDEA

1. Open the project in IntelliJ IDEA
2. Wait for Gradle to sync and download dependencies

### 3. Run the Mod

```bash
./gradlew :26.2-fabric:runClient
```

The Minecraft projects are `:26.2-fabric`, `:26.3-fabric` and `:26.4.1-fabric`. The 26.4.1 build also supports 26.4. Shared sources in `src/` target 26.2. IntelliJ also gets a **Minecraft Client** run configuration per version.

### 4. Build the Mod

```bash
# Build all versions
./gradlew build

# Build one version
./gradlew :26.2-fabric:build
./gradlew :26.3-fabric:build
./gradlew :26.4.1-fabric:build

# Run detekt
./gradlew detektMain detektTest -PenableDetekt=true
```

Built JARs will be in `build/versions/`.

## Project Structure

```
SBO-Kotlin/
├── src/
│   └── main/
│       └── kotlin/
│           └── net/sbo/mod/
│       ├── java/net/sbo/mod/mixin/        # Mixins (Java)
│       └── kotlin/
│           └── net/sbo/mod/
│               ├── SBO.kt                # Main mod entry point
│               ├── config/                # Config framework and settings GUI
│               ├── customizer/            # SBO Customizer
│               ├── diana/                 # Diana event logic
│               │   ├── burrows/           # Burrow detection
│               │   ├── guesses/           # Spade and arrow guesses
│               │   ├── guide/             # Diana guide
│               │   ├── tracker/           # Diana trackers
│               │   ├── achievements/      # Achievement system
│               │   └── ...
│               ├── general/               # General commands
│               ├── guis/                  # GUI screens
│               ├── overlays/              # On-screen overlays
│               ├── partyfinder/           # Party finder feature
│               ├── profileviewer/         # Profile viewer
│               ├── qol/                   # QOL features
│               ├── settings/              # Settings
│               │   └── categories/        # Setting categories
│               └── utils/                 # Utilities
│                   ├── waypoint/          # Waypoint management
│                   ├── render/            # Rendering helpers
│                   ├── chat/              # Chat utilities
│                   └── ...
├── versions/                              # One project per Minecraft version, plus common/
├── event-processor/                       # KSP processor for @SboEvent and @SboModule
├── detekt-rules/                          # Own detekt rules
├── build.gradle                           # Build configuration
└── gradle.properties                      # Version and dependency versions
```

## Adding New Features

### 1. Add a Setting

Settings are defined in `src/main/kotlin/net/sbo/mod/settings/categories/`. Create or extend a category:

```kotlin
object MyCategory : Category("My Category") {
    var mySetting by boolean(true) {
        this.name = literal("My Setting")
        this.since = "0.8.1"
        this.description = literal("Description of my setting")
    }
}
```

Set `since` to the version the setting first ships in, so What's New lists it. See [DOCS.md](DOCS.md#settings) for all setting types.

Don't forget to register the category in `Settings.kt`:

```kotlin
category(MyCategory)
```

### 2. Add a Command

Use the `Register.command()` helper:

```kotlin
Register.command("mycommand", "myalias") { args ->
    // Handle command
    // args contains any arguments passed after the command
}
```

### 3. Add Keybinds

Keybinds are settings in `settings/categories/Keybinds.kt`:

```kotlin
var myKey by keybind {
    this.name = literal("My Key")
    this.description = literal("What the key does.")
}
```

Then add an action to the list in `utils/input/SboKeyBinds.kt`:

```kotlin
Action({ Keybinds.myKey }) { /* action */ },
```

### 4. Add Overlay

1. Create a new file in `overlays/`
2. Create an `Overlay` (`utils/overlay/Overlay.kt`), it registers itself with `OverlayManager`

### 5. Using the Event System

The mod uses a custom event system. For detailed documentation on:
- `@SboEvent` annotation
- Creating and emitting custom events
- Event priorities
- Helper functions

See [DOCS.md](DOCS.md).

## Code Style

- **Language**: Kotlin
- **Indentation**: 4 spaces (not tabs)
- **Line endings**: keep the line endings a file already has
- **Max line length**: 120 characters (soft guideline)
- **Detekt**: CI runs detekt on every push and PR, fix its findings

### Naming Conventions

- Use camelCase for variables and functions
- Use PascalCase for classes and types
- Use SCREAMING_SNAKE_CASE for constants
- Prefix boolean variables with `is`, `has`, `should`, etc.

## Pull Request Guidelines

1. **Target Branch**: Submit PRs to the `dev` branch. All development happens on `dev`. The `stable` branch holds the released code and only gets `dev` merged in for a release.
2. **Branch naming**: Use descriptive branch names like `feature/new-tracker` or `fix/burrow-detection`
3. **Commit messages**: Use clear, concise messages describing what changed
4. **Testing**: Test your changes in-game before submitting
5. **PR Description**: Explain what your change does and why it's needed

### Before Submitting

- [ ] Code compiles without errors
- [ ] Mod runs without crashes
- [ ] New settings have a description and `since`
- [ ] New Features are documented in the [README.md](README.md)
- [ ] No debug print statements left in code

## Common Issues

### "Gradle sync failed"
Try:
```bash
./gradlew --refresh-dependencies
```

### "Missing Minecraft"
Make sure you've opened the project in IntelliJ so Gradle can download Minecraft.

## Resources

- [Fabric Docs](https://fabricmc.net/wiki/documentation:fabric_mod_json)
- [WeaveUI Docs](https://skyblockoverhaul.github.io/maven/weaveui/)

## License

By contributing, you agree that your code will be licensed under the license in the repository.
