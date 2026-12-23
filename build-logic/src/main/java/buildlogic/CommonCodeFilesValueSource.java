package buildlogic;

import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.provider.ValueSource;
import org.gradle.api.provider.ValueSourceParameters;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.Set;
import java.util.TreeSet;

/** Only changes to the set of marked paths should invalidate the configuration cache. */
public abstract class CommonCodeFilesValueSource implements ValueSource<Set<String>, CommonCodeFilesValueSource.Parameters> {
    public interface Parameters extends ValueSourceParameters {
        DirectoryProperty getSourceDirectory();
    }

    @Override
    public Set<String> obtain() {
        final var paths = new TreeSet<String>();
        getParameters().getSourceDirectory().getAsFileTree().matching(patterns -> patterns.include("**/*.kt"))
                .visit(entry -> {
                    if (!entry.isDirectory() && isCommonCode(entry.getFile())) {
                        paths.add(entry.getRelativePath().getPathString());
                    }
                });
        return paths;
    }

    private static boolean isCommonCode(final File file) {
        try (final var reader = Files.newBufferedReader(file.toPath())) {
            for (String line; (line = reader.readLine()) != null && !line.startsWith("package "); ) {
                if (line.trim().equals("@file:CommonCode")) return true;
            }
            return false;
        } catch (final IOException exception) {
            throw new UncheckedIOException("Could not read Kotlin source " + file, exception);
        }
    }
}
