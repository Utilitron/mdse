package io.mdse.generation.bootstrap;

import io.mdse.generation.exception.CompilationException;
import io.mdse.generation.compiler.CompilationProvider;
import io.mdse.generation.compiler.CompilationResult;
import io.mdse.generation.compiler.JdkCompiler;
import io.mdse.generation.descriptor.EntityDescriptor;
import io.mdse.generation.loader.ClassLoaderRegistry;
import io.mdse.generation.loader.SessionClassLoader;
import io.mdse.generation.source.GenerationTarget;
import io.mdse.generation.source.JpaEntityGenerator;
import io.mdse.generation.source.SourceGenerator;
import io.mdse.metadata.introspection.JdbcSchemaIntrospector;
import io.mdse.metadata.registry.SchemaRegistry;
import io.mdse.metadata.schema.TableSchema;

import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Main orchestrator for runtime code generation.
 *
 * Workflow:
 * 1. Look up the tables
 * 2. Convert to EntityDescriptors
 * 3. Generate source code
 * 4. Compile to bytecode
 * 5. Load into isolated classloader
 * 6. Return GenerationSession
 *
 * Compiling needs a JDK, and the jakarta.persistence classes as ordinary jar files on the class path.
 * It doesn't work from inside a packaged Spring Boot jar. {@link JpaEntityGenerator} alone does.
 *
 * This class ties together all the generation layers.
 */
public class GenerationOrchestrator {
    
    private final JdbcSchemaIntrospector introspector;
    private final SchemaRegistry schemaRegistry;
    private final ClassLoaderRegistry classLoaderRegistry;
    private final CompilationProvider compilationProvider;
    private final Map<GenerationTarget, SourceGenerator> generators;
    
    /**
     * Create with default components
     */
    public GenerationOrchestrator(
            JdbcSchemaIntrospector introspector,
            SchemaRegistry schemaRegistry) {
        this(introspector, schemaRegistry, new JdkCompiler(), new ClassLoaderRegistry());
    }
    
    /**
     * Create with custom compilation provider
     */
    public GenerationOrchestrator(
            JdbcSchemaIntrospector introspector,
            SchemaRegistry schemaRegistry,
            CompilationProvider compilationProvider,
            ClassLoaderRegistry classLoaderRegistry) {
        this.introspector = introspector;
        this.schemaRegistry = schemaRegistry;
        this.compilationProvider = compilationProvider;
        this.classLoaderRegistry = classLoaderRegistry;
        
        // Register default generators
        this.generators = new HashMap<>();
        this.generators.put(GenerationTarget.JPA, new JpaEntityGenerator());
    }
    
    /**
     * Register a custom generator
     */
    public void registerGenerator(SourceGenerator generator) {
        generators.put(generator.getTarget(), generator);
    }
    
    /**
     * Generate entities from all tables in the schema
     */
    public GenerationSession generateAll(GenerationConfig config)
            throws CompilationException {
        
        return generateTables(config, introspector.introspectAll().stream().map(TableSchema::getTableName).toList());
    }
    
    /**
     * Generate entities for specific tables only. Foreign keys to other tables become
     * plain columns, because there is no class to refer to.
     */
    public GenerationSession generateTables(
            GenerationConfig config,
            Collection<String> tableNames)
            throws CompilationException {
        
        long startTime = System.currentTimeMillis();
        
        SourceGenerator generator = generators.get(config.getTarget());
        if (generator == null) {
            throw new IllegalStateException(
                    "No generator registered for target: " + config.getTarget()
            );
        }
        
        // 1. Look the tables up
        List<TableSchema> schemas = tableNames.stream().map(schemaRegistry::getRequired).toList();
        Set<String> chosen = schemas.stream().map(schema -> schema.getTableName().toLowerCase(Locale.ROOT))
                .collect(Collectors.toSet());
        
        // 2. Convert to EntityDescriptors
        List<EntityDescriptor> descriptors = schemas.stream()
                .map(schema -> schema.toBuilder().clearForeignKeys()
                        .foreignKeys(schema.getForeignKeys().stream()
                                .filter(key -> chosen.contains(key.getReferencedTable().toLowerCase(Locale.ROOT)))
                                .toList())
                        .build())
                .map(schema -> EntityDescriptor.from(schema, config.getPackageName()))
                .toList();
        
        // 3. Generate source code
        Map<String, String> allSources = new LinkedHashMap<>();
        for (EntityDescriptor descriptor : descriptors) {
            allSources.putAll(generator.generate(descriptor));
        }
        
        // 4. Compile
        long compilationStart = System.currentTimeMillis();
        CompilationResult compilationResult = compilationProvider.compile(
                allSources,
                Thread.currentThread().getContextClassLoader()
        );
        long compilationTime = System.currentTimeMillis() - compilationStart;
        
        // 5. Create session classloader
        String sessionId = UUID.randomUUID().toString();
        SessionClassLoader classLoader = new SessionClassLoader(
                sessionId,
                compilationResult.getClassBytesMap(),
                Thread.currentThread().getContextClassLoader()
        );
        
        // Register session
        classLoaderRegistry.register(classLoader);
        
        // 6. Build statistics
        long totalTime = System.currentTimeMillis() - startTime;
        
        GenerationStats stats = GenerationStats.builder()
                .totalTables(schemas.size())
                .generatedEntities(descriptors.size())
                .totalFields(descriptors.stream()
                        .mapToInt(d -> d.getFields().size())
                        .sum())
                .totalRelationships(descriptors.stream()
                        .mapToInt(d -> d.getRelationships().size())
                        .sum())
                .compilationTimeMs(compilationTime)
                .totalTimeMs(totalTime)
                .totalBytecodeSize(classLoader.getStats().getTotalBytecodeSize())
                .build();
        
        // 7. Return session
        return GenerationSession.builder()
                .sessionId(sessionId)
                .createdAt(Instant.now())
                .classLoader(classLoader)
                .descriptors(descriptors)
                .sources(allSources)
                .stats(stats)
                .build();
    }
    
    /**
     * Get a previously generated session
     */
    public Optional<SessionClassLoader> getSession(String sessionId) {
        return classLoaderRegistry.get(sessionId);
    }
    
    /**
     * Remove a session (allows GC)
     */
    public void removeSession(String sessionId) {
        classLoaderRegistry.remove(sessionId);
    }
    
    /**
     * Get active session count
     */
    public int getActiveSessionCount() {
        return classLoaderRegistry.getActiveSessionCount();
    }
}


