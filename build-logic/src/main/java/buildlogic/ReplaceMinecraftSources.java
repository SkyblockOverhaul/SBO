package buildlogic;

import org.gradle.api.DefaultTask;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.FileSystemOperations;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.tasks.CacheableTask;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputFiles;
import org.gradle.api.tasks.OutputDirectory;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;

import javax.inject.Inject;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;

@CacheableTask
public abstract class ReplaceMinecraftSources extends DefaultTask {
    @InputFiles
    @PathSensitive(PathSensitivity.RELATIVE)
    public abstract ConfigurableFileCollection getSources();

    // Flat alternating token/replacement values preserve replacement order in the build-cache key.
    @Input
    public abstract ListProperty<String> getReplacements();

    @OutputDirectory
    public abstract DirectoryProperty getOutputDirectory();

    @Inject
    protected abstract FileSystemOperations getFileSystemOperations();

    @TaskAction
    public void replaceSources() throws IOException {
        var output = getOutputDirectory().get().getAsFile();
        getFileSystemOperations().delete(spec -> spec.delete(output));
        var outputPath = Files.createDirectories(output.toPath());
        var replacements = getReplacements().get();

        getSources().getAsFileTree().visit(details -> {
            if (details.isDirectory()) return;

            var destination = outputPath.resolve(details.getRelativePath().getPathString());
            try {
                Files.createDirectories(destination.getParent());
                var content = Files.readString(details.getFile().toPath());
                for (int i = 0; i < replacements.size(); i += 2) {
                    content = content.replace(replacements.get(i), replacements.get(i + 1));
                }
                Files.writeString(destination, content);
            } catch (IOException exception) {
                throw new UncheckedIOException("Cannot replace sources in " + details.getFile(), exception);
            }
        });
    }
}
