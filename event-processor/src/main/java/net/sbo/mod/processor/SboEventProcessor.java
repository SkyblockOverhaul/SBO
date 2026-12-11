package net.sbo.mod.processor;

import com.google.devtools.ksp.processing.CodeGenerator;
import com.google.devtools.ksp.processing.Dependencies;
import com.google.devtools.ksp.processing.KSPLogger;
import com.google.devtools.ksp.processing.Resolver;
import com.google.devtools.ksp.processing.SymbolProcessor;
import com.google.devtools.ksp.symbol.ClassKind;
import com.google.devtools.ksp.symbol.KSAnnotated;
import com.google.devtools.ksp.symbol.KSClassDeclaration;
import com.google.devtools.ksp.symbol.KSDeclaration;
import com.google.devtools.ksp.symbol.KSFile;
import com.google.devtools.ksp.symbol.KSFunctionDeclaration;
import com.google.devtools.ksp.symbol.KSName;
import com.google.devtools.ksp.symbol.KSTypeAlias;

import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.google.devtools.ksp.UtilsKt.getDeclaredFunctions;
import static com.google.devtools.ksp.UtilsKt.isPrivate;
import static kotlin.sequences.SequencesKt.firstOrNull;

public final class SboEventProcessor implements SymbolProcessor {
    private static final String SBO_EVENT_ANNOTATION = "net.sbo.mod.utils.events.annotations.SboEvent";
    private static final String SBO_MODULE_ANNOTATION = "net.sbo.mod.utils.events.annotations.SboModule";

    private final CodeGenerator codeGenerator;
    private final KSPLogger logger;
    private final Set<String> generatedOwners = new HashSet<>();
    private final Set<String> generatedModules = new HashSet<>();

    public SboEventProcessor(CodeGenerator codeGenerator, KSPLogger logger) {
        this.codeGenerator = codeGenerator;
        this.logger = logger;
    }

    @Override
    public List<KSAnnotated> process(Resolver resolver) {
        var modules = resolver.getSymbolsWithAnnotation(SBO_MODULE_ANNOTATION, false).iterator();
        while (modules.hasNext()) {
            if (modules.next() instanceof KSClassDeclaration module) writeModule(module);
        }

        Map<KSClassDeclaration, List<KSFunctionDeclaration>> classSymbols = new LinkedHashMap<>();
        var symbols = resolver.getSymbolsWithAnnotation(SBO_EVENT_ANNOTATION, false).iterator();
        while (symbols.hasNext()) {
            if (symbols.next() instanceof KSFunctionDeclaration function) {
                var owner = function.getParentDeclaration() instanceof KSClassDeclaration clazz ? clazz : null;
                classSymbols.computeIfAbsent(owner, ignored -> new ArrayList<>()).add(function);
            }
        }

        List<KSAnnotated> deferredSymbols = new ArrayList<>();
        classSymbols.forEach((owner, functions) -> processOwner(owner, functions, deferredSymbols));
        return deferredSymbols;
    }

    private void processOwner(KSClassDeclaration owner, List<KSFunctionDeclaration> functions,
                              List<KSAnnotated> deferredSymbols) {
        if (owner == null) {
            functions.forEach(function -> logger.error("@SboEvent can only be used inside objects", function));
            return;
        }
        if (owner.getClassKind() != ClassKind.OBJECT) {
            logger.error("@SboEvent can only be used inside objects: " + owner.getSimpleName().asString(), owner);
            return;
        }

        String ownerName = registrarName(owner);
        if (generatedOwners.contains(ownerName)) return;

        String instanceRef = qualifiedName(owner);
        if (instanceRef == null) {
            logger.error("Cannot resolve listener owner " + ownerName, owner);
            return;
        }

        List<String> listeners = new ArrayList<>();
        boolean hasInvalidFunctions = false;
        boolean hasUnresolvedTypes = false;
        for (var function : functions) {
            var parameters = function.getParameters();
            if (parameters.size() != 1) {
                logger.error("@SboEvent functions must have exactly one parameter", function);
                hasInvalidFunctions = true;
                continue;
            }

            var parameterType = parameters.getFirst().getType().resolve();
            if (parameterType.isError()) {
                hasUnresolvedTypes = true;
                continue;
            }

            var declaration = parameterType.getDeclaration();
            while (declaration instanceof KSTypeAlias alias) {
                declaration = alias.getType().resolve().getDeclaration();
            }
            String functionName = function.getSimpleName().asString();
            String typeName = qualifiedName(declaration);
            if (typeName == null) {
                logger.error("Cannot resolve type for " + functionName, function);
                hasInvalidFunctions = true;
                continue;
            }

            int typeParameterCount = declaration instanceof KSClassDeclaration clazz ? clazz.getTypeParameters().size() : 0;
            String castType = typeParameterCount == 0 ? typeName
                    : typeName + "<" + String.join(", ", Collections.nCopies(typeParameterCount, "*")) + ">";
            listeners.add(typeName + "\t" + castType + "\t" + priority(function) + "\t" + instanceRef + "." + functionName);
        }

        if (hasUnresolvedTypes) {
            deferredSymbols.addAll(functions);
            return;
        }
        if (hasInvalidFunctions) return;

        Set<KSFile> sources = new LinkedHashSet<>();
        for (var function : functions) {
            var source = function.getContainingFile();
            if (source != null) sources.add(source);
        }
        if (sources.isEmpty()) {
            logger.error("Cannot determine source dependencies for " + ownerName, owner);
            return;
        }

        String metadataPath = "sbo-event-listeners/" + ownerName.replace('.', '/');
        writeMetadata(metadataPath, "tsv", String.join("\n", listeners) + "\n", sources.toArray(KSFile[]::new));
        generatedOwners.add(ownerName);
    }

    private void writeModule(KSClassDeclaration module) {
        String name = qualifiedName(module);
        if (name == null) {
            logger.error("Cannot resolve the name of this @SboModule", module);
            return;
        }
        if (generatedModules.contains(name)) return;
        if (module.getClassKind() != ClassKind.OBJECT) {
            logger.error("@SboModule can only be used on objects: " + name, module);
            return;
        }

        var initializer = firstOrNull(getDeclaredFunctions(module), function ->
                function.getSimpleName().asString().equals("init") && function.getParameters().isEmpty());
        if (initializer == null || isPrivate(initializer)) {
            logger.error("@SboModule " + name + " needs a fun init() without parameters that is not private", module);
            return;
        }

        var source = module.getContainingFile();
        if (source == null) {
            logger.error("Cannot determine the source file of " + name, module);
            return;
        }

        // One isolating file per module lets KSP remove or update the entry with its owning source.
        writeMetadata("sbo-modules/" + name.replace('.', '/'), "txt", name, source);
        generatedModules.add(name);
    }

    private void writeMetadata(String path, String extension, String content, KSFile... sources) {
        var dependencies = new Dependencies(false, sources);
        try (var writer = new OutputStreamWriter(codeGenerator.createNewFileByPath(dependencies, path, extension),
                StandardCharsets.UTF_8)) {
            writer.write(content);
        } catch (IOException exception) {
            throw new UncheckedIOException("Cannot write metadata to " + path + "." + extension, exception);
        }
    }

    private static String registrarName(KSClassDeclaration owner) {
        List<String> names = new ArrayList<>();
        for (KSDeclaration current = owner; current instanceof KSClassDeclaration; current = current.getParentDeclaration()) {
            String name = current.getSimpleName().asString();
            names.addFirst(name.length() + "_" + name);
        }
        // Keep the former registrar sort order for listeners with equal priority.
        return owner.getPackageName().asString() + ".SboEvent_" + String.join("_", names) + "_SboEventRegister";
    }

    private static String qualifiedName(KSDeclaration declaration) {
        KSName name = declaration.getQualifiedName();
        return name == null ? null : name.asString();
    }

    private static int priority(KSFunctionDeclaration function) {
        var annotations = function.getAnnotations().iterator();
        while (annotations.hasNext()) {
            var annotation = annotations.next();
            if (!annotation.getShortName().asString().equals("SboEvent") ||
                    !SBO_EVENT_ANNOTATION.equals(qualifiedName(annotation.getAnnotationType().resolve().getDeclaration()))) {
                continue;
            }
            for (var argument : annotation.getArguments()) {
                var name = argument.getName();
                if (name != null && name.getShortName().equals("priority")) {
                    Object value = argument.getValue();
                    if (value == null) return 1;
                    try {
                        return Integer.parseInt(value.toString());
                    } catch (NumberFormatException ignored) {
                        return 1;
                    }
                }
            }
            break;
        }
        return 1;
    }
}
