package buildlogic;

import org.gradle.api.DefaultTask;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.tasks.CacheableTask;
import org.gradle.api.tasks.InputFiles;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.TreeMap;

@CacheableTask
public abstract class GenerateSboEventRegistry extends DefaultTask {
    @InputFiles
    @PathSensitive(PathSensitivity.RELATIVE)
    public abstract ConfigurableFileCollection getListenerMetadata();

    @InputFiles
    @PathSensitive(PathSensitivity.RELATIVE)
    public abstract ConfigurableFileCollection getModuleMetadata();

    @OutputFile
    public abstract RegularFileProperty getRegistryFile();

    @TaskAction
    public final void generate() throws IOException {
        final var listeners = sortedFiles(getListenerMetadata());
        final var modules = sortedFiles(getModuleMetadata());

        final var source = generateSource(listeners.values()) + generateModules(modules.values());
        final var output = getRegistryFile().get().getAsFile().toPath();
        Files.createDirectories(output.getParent());
        if (!Files.exists(output) || !Files.readString(output).equals(source)) {
            Files.writeString(output, source);
        }
    }

    /** The files sorted by their relative path, so the generated code does not depend on the file system order. */
    private static TreeMap<String, Path> sortedFiles(ConfigurableFileCollection files) {
        final var sorted = new TreeMap<String, Path>();
        files.getAsFileTree().visit(details -> {
            if (!details.isDirectory()) {
                final var path = details.getRelativePath().getPathString();
                sorted.put(path.replace('/', '.'), details.getFile().toPath());
            }
        });
        return sorted;
    }

    /** SboModules.initAll() calls init() of every @SboModule object, sorted by full class name. */
    static String generateModules(Iterable<Path> metadata) throws IOException {
        final var source = new StringBuilder("""

                internal object SboModules {
                    fun initAll() {
                """);
        for (final var path : metadata) {
            for (final var line : Files.readAllLines(path)) {
                if (!line.isBlank()) {
                    source.append("        ").append(line.strip()).append(".init()\n");
                }
            }
        }
        return source.append("    }\n}\n").toString();
    }

    static String generateSource(Iterable<Path> metadata) throws IOException {
        final var listeners = new ArrayList<Listener>();
        final var byEvent = new TreeMap<String, List<Listener>>();
        for (final var path : metadata) {
            for (final var line : Files.readAllLines(path)) {
                final var fields = line.split("\t");
                if (fields.length != 4) {
                    throw new IOException("Invalid SBO event listener in " + path + ": " + line);
                }
                final var listener = new Listener(fields[0], fields[1], Integer.parseInt(fields[2]), fields[3]);
                listeners.add(listener);
                byEvent.computeIfAbsent(listener.eventType(), ignored -> new ArrayList<>()).add(listener);
            }
        }

        final var source = new StringBuilder("""
                package net.sbo.mod.utils.events

                internal object SboEventGeneratedRegistry {
                    fun eventId(eventType: Class<*>): Int = when (eventType) {
                """);
        int eventId = 0;
        for (final var eventType : byEvent.keySet()) {
            source.append("        ").append(eventType).append("::class.java -> ").append(eventId++).append('\n');
        }
        source.append("""
                        else -> -1
                    }

                    fun emit(eventId: Int, event: Any) {
                        when (eventId) {
                """);
        eventId = 0;
        for (final var handlers : byEvent.values()) {
            // Stable sort preserves registration order among handlers with equal priority.
            handlers.sort(Comparator.comparingInt(Listener::priority).reversed());
            source.append("            ").append(eventId++).append(" -> {\n");
            source.append("                val typedEvent = event as ").append(handlers.getFirst().castType()).append('\n');
            for (final var handler : handlers) {
                source.append("                ").append(handler.function()).append("(typedEvent)\n");
            }
            source.append("            }\n");
        }
        source.append("""
                        }
                    }

                    fun registerAll() {
                """);
        for (final var listener : listeners) {
            source.append("        SBOEvent.onAnnotated(").append(listener.eventType()).append("::class, ")
                    .append(listener.priority()).append(") { event -> ").append(listener.function()).append("(event) }\n");
        }
        return source.append("    }\n}\n").toString();
    }

    private record Listener(String eventType, String castType, int priority, String function) {}
}
