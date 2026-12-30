package io.mdse.metadata.introspection;

import io.mdse.metadata.registry.SchemaRegistry;
import io.mdse.metadata.schema.TableSchema;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.util.Collection;

/**
 * Fills a {@link SchemaRegistry} with the tables found in a database.
 * Call {@link #load()} once the tables exist, and again after the database structure changes.
 */
@RequiredArgsConstructor
@Slf4j
public class SchemaRegistryLoader {
    
    private final SchemaIntrospector introspector;
    private final SchemaRegistry schemaRegistry;
    
    /**
     * Read the default schema and register every table in it. Tables that are already
     * registered are replaced. Tables that no longer exist in the database are kept.
     *
     * @return the number of tables registered
     */
    public int load() {
        Collection<TableSchema> tables = introspector.introspectAll();
        tables.forEach(schemaRegistry::register);
        log.info("Registered {} tables", tables.size());
        return tables.size();
    }
}
