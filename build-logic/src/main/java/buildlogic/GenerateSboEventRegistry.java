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
import java.util.TreeSet;

@CacheableTask
public abstract class GenerateSboEventRegistry extends DefaultTask {
    @InputFiles
    @PathSensitive(PathSensitivity.RELATIVE)
    public abstract ConfigurableFileCollection getRegistrars();

    @OutputFile
    public abstract RegularFileProperty getRegistryFile();

    @TaskAction
    public final void generate() throws IOException {
        final var registrars = new TreeSet<String>();
        getRegistrars().getAsFileTree().visit(details -> {
            if (!details.isDirectory()) {
                final var path = details.getRelativePath().getPathString();
                registrars.add(path.substring(0, path.length() - ".kt".length()).replace('/', '.'));
            }
        });

        final var source = new StringBuilder("""
                package net.sbo.mod.utils.events

                object SboEventGeneratedRegistry {
                    fun registerAll() {
                """);
        registrars.forEach(name -> source.append("        ").append(name).append(".register()\n"));
        source.append("    }\n}\n");

        final var output = getRegistryFile().get().getAsFile().toPath();
        Files.createDirectories(output.getParent());
        final var text = source.toString();
        if (!Files.exists(output) || !Files.readString(output).equals(text)) {
            Files.writeString(output, text);
        }
    }
}
