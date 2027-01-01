package io.mdse.ui;

import io.mdse.generation.descriptor.EntityDescriptor;
import io.mdse.generation.source.JpaEntityGenerator;
import io.mdse.metadata.schema.TableSchema;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Writes JPA entities for designed tables. It only makes source code, so unlike GenerationOrchestrator it needs no
 * compiler and works from the packaged jar.
 */
@Service
public class CodeService {
    
    private static final String PACKAGE = "[a-z_][a-z0-9_]*(\\.[a-z_][a-z0-9_]*)*";
    
    private final JpaEntityGenerator generator = new JpaEntityGenerator();
    
    /** @return the source code by full class name */
    public Map<String, String> generate(List<TableSchema> tables, String packageName) {
        if (!packageName.matches(PACKAGE)) {
            throw new DesignException("A package name looks like com.example.model");
        }
        if (tables.isEmpty()) {
            throw new DesignException("Choose at least one table");
        }
        Set<String> chosen = tables.stream().map(table -> table.getTableName().toLowerCase()).collect(Collectors.toSet());
        Map<String, String> sources = new TreeMap<>();
        for (TableSchema table : tables) {
            check(table, chosen);
            generator.generate(EntityDescriptor.from(table, packageName)).forEach((className, source) -> {
                if (sources.put(className, source) != null) {
                    throw new DesignException("Two of the tables would both become the class " + className
                            + ". Leave one of them out.");
                }
            });
        }
        return sources;
    }
    
    private static void check(TableSchema table, Set<String> chosen) {
        if (table.getColumns().stream().noneMatch(column -> column.isPrimaryKey())) {
            throw new DesignException(table.getTableName() + " has no primary key, which an entity needs");
        }
        table.getForeignKeys().forEach(key -> {
            if (!chosen.contains(key.getReferencedTable().toLowerCase())) {
                throw new DesignException(table.getTableName() + " refers to " + key.getReferencedTable()
                        + ", so choose that table too");
            }
        });
    }
    
    public byte[] zip(Map<String, String> sources) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            for (Map.Entry<String, String> source : sources.entrySet()) {
                zip.putNextEntry(new ZipEntry(source.getKey().replace('.', '/') + ".java"));
                zip.write(source.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }
}
