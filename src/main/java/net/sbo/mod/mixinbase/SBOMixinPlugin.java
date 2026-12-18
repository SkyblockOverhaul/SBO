package net.sbo.mod.mixinbase;

import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import org.jspecify.annotations.NonNull;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Adapted from <a href="https://raw.githubusercontent.com/hannibal002/SkyHanni/refs/heads/beta/src/main/java/at/hannibal2/skyhanni/mixins/init/SkyHanniMixinPlugin.java">...</a>
 */
public final class SBOMixinPlugin implements IMixinConfigPlugin {
    private static final @NonNull String MIXIN_BASE_DIR = "net/sbo/mod/mixin/";
    private static final @NonNull Logger LOGGER = LoggerFactory.getLogger("sbo-mixinplugin");
    /** JVM property sbo.lite=true leaves out the customizer mixins, so the customizer never touches rendering, chat or the tab list. */
    private static final boolean LITE = Boolean.getBoolean("sbo.lite");
    /** Mixins into other mods that only exist to show customizers in their tab lists. */
    private static final @NonNull List<@NonNull String> CUSTOMIZER_COMPAT = List.of(
        "compat.SkyHanniAdvancedPlayerListMixin",
        "compat.SkyHanniTabListDataMixin",
        "compat.SkyblockAddonsTabLineMixin",
        "compat.SkyblockAddonsTabListParserMixin",
        "compat.SkyblockAddonsTabListRendererMixin",
        "compat.SkyblockerPlayerElementMixin",
        "compat.SkysoftBetterTabRowMixin"
    );
    private static final @NonNull List<@NonNull String> mixins = SBOMixinPlugin.findMixins();

    public SBOMixinPlugin() {
        super();
    }

    @Override
    public final boolean shouldApplyMixin(@NonNull final String targetClassName, @NonNull final String mixinClassName) {
        return false;
    }

    private static final @NonNull URL baseUrl(@NonNull final URL classUrl) {
        final var string = classUrl.toString();
        if ("jar".equals(classUrl.getProtocol())) {
            try {
                return new URI(string.substring(4, string.lastIndexOf('!'))).toURL();
            } catch (final URISyntaxException | MalformedURLException e) {
                throw new RuntimeException(e);
            }
        }
        if (string.endsWith(".class")) {
            try {
                return new URI(string.replace("\\", "/")
                    .replace(SBOMixinPlugin.class.getCanonicalName().replace(".", "/") + ".class", ""))
                    .toURL();
            } catch (final URISyntaxException | MalformedURLException e) {
                throw new RuntimeException(e);
            }
        }
        return classUrl;
    }

    private static final void tryAddMixinClass(@NonNull final String className, @NonNull final List<@NonNull String> mixins) {
        final var norm = (className.endsWith(".class") ? className.substring(0, className.length() - ".class".length()) : className)
            .replace("\\", "/");
        if (norm.startsWith(SBOMixinPlugin.MIXIN_BASE_DIR) && !norm.endsWith("/")) {
            // Mixins in sub folders are named relative to the mixin package with dots, like "customizer.ChatComponentMixin"
            mixins.add(norm.substring(SBOMixinPlugin.MIXIN_BASE_DIR.length()).replace('/', '.'));
        }
    }

    private static final void walkDir(@NonNull final Path file, @NonNull final List<@NonNull String> mixins) {
        LOGGER.info("Trying to find mixins from directory");
        try (final var classes = Files.walk(file.resolve(SBOMixinPlugin.MIXIN_BASE_DIR))) {
            classes.filter(Files::isRegularFile)
                .map(it -> file.relativize(it).toString())
                .forEach(it -> SBOMixinPlugin.tryAddMixinClass(it, mixins));
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static final void walkJar(@NonNull final Path file, @NonNull final List<@NonNull String> mixins) {
        LOGGER.info("Trying to find mixins from jar file");
        try (final var zis = new ZipInputStream(Files.newInputStream(file))) {
            ZipEntry next;
            while ((next = zis.getNextEntry()) != null) {
                SBOMixinPlugin.tryAddMixinClass(next.getName(), mixins);
                zis.closeEntry();
            }
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static final @NonNull List<@NonNull String> findMixins() {
        LOGGER.info("Trying to discover mixins");
        final var discoveredMixins = new ArrayList<String>();
        final var classUrl = SBOMixinPlugin.class.getProtectionDomain().getCodeSource().getLocation();
        LOGGER.info("Found classes at {}", classUrl);
        final Path file;
        try {
            file = Paths.get(SBOMixinPlugin.baseUrl(classUrl).toURI());
        } catch (final URISyntaxException e) {
            throw new RuntimeException(e);
        }
        LOGGER.info("Base directory found at {}", file);
        if (Files.isDirectory(file)) {
            SBOMixinPlugin.walkDir(file, discoveredMixins);
        } else {
            SBOMixinPlugin.walkJar(file, discoveredMixins);
        }
        if (SBOMixinPlugin.LITE) {
            discoveredMixins.removeIf(it -> it.startsWith("customizer.") || SBOMixinPlugin.CUSTOMIZER_COMPAT.contains(it));
        }
        LOGGER.info("Found mixins ({}): {}", discoveredMixins.size(), discoveredMixins);

        return List.copyOf(discoveredMixins);
    }

    @Override
    public final @NonNull List<@NonNull String> getMixins() {
        return SBOMixinPlugin.mixins;
    }

    @Override
    public final void postApply(@NonNull final String targetClassName, @NonNull final ClassNode targetClass, @NonNull final String mixinClassName, @NonNull final IMixinInfo mixinInfo) {
        // Runs while game classes load, where an exception would crash the game; the check is only a diagnosis
        try {
            MixinHealth.check(targetClassName, targetClass, mixinClassName);
        } catch (final Throwable t) {
            LOGGER.error("Could not check mixin {}", mixinClassName, t);
        }
    }
}
