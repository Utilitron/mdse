package io.mdse.dynamic.dependency;

import io.mdse.dynamic.exception.RecordNotFoundException;
import io.mdse.dynamic.model.DynamicRecord;
import io.mdse.dynamic.repository.DynamicRepository;
import io.mdse.metadata.registry.SchemaRegistry;
import io.mdse.metadata.schema.ForeignKeySchema;
import io.mdse.metadata.schema.TableSchema;

import lombok.RequiredArgsConstructor;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Finds the rows that point at a record, to tell whether it can be deleted.
 *
 * Only direct references are checked. If a delete cascades to other rows, those rows may
 * themselves be blocked by references of their own, and the database then refuses the delete.
 * Only tables in the {@link SchemaRegistry} are searched.
 */
@RequiredArgsConstructor
public class RecordDependencyChecker {
    
    private final SchemaRegistry schemaRegistry;
    private final DynamicRepository repository;
    
    /**
     * Find every foreign key with rows pointing at the given record.
     *
     * @throws RecordNotFoundException if the record does not exist
     */
    public List<RecordReference> findReferences(String tableName, Object id) {
        TableSchema target = schemaRegistry.getRequired(tableName);
        DynamicRecord record = repository.findById(tableName, id)
                .orElseThrow(() -> new RecordNotFoundException(
                        "No record found with id " + id + " in table " + tableName));
        
        List<RecordReference> references = new ArrayList<>();
        for (TableSchema source : schemaRegistry.getAll()) {
            for (ForeignKeySchema foreignKey : source.getForeignKeys()) {
                if (pointsAt(foreignKey, target)) {
                    long rows = countRows(source, foreignKey, target, record);
                    if (rows > 0) {
                        references.add(new RecordReference(foreignKey, rows));
                    }
                }
            }
        }
        return references;
    }
    
    /**
     * Find the references that stop the record from being deleted.
     * An empty list means that no row directly blocks the delete.
     */
    public List<RecordReference> findBlockingReferences(String tableName, Object id) {
        return findReferences(tableName, id).stream()
                .filter(RecordReference::isBlocking)
                .toList();
    }
    
    private static boolean pointsAt(ForeignKeySchema foreignKey, TableSchema target) {
        boolean sameSchema = foreignKey.getReferencedSchema() == null
                || target.getSchemaName() == null
                || foreignKey.getReferencedSchema().equalsIgnoreCase(target.getSchemaName());
        return sameSchema && target.getTableName().equalsIgnoreCase(foreignKey.getReferencedTable());
    }
    
    private long countRows(TableSchema source, ForeignKeySchema foreignKey, TableSchema target, DynamicRecord record) {
        Map<String, Object> criteria = new LinkedHashMap<>();
        boolean pointsAtItself = foreignKey.isSelfReferencing();
        
        for (int i = 0; i < foreignKey.getSourceColumns().size(); i++) {
            String sourceColumn = source.getColumn(foreignKey.getSourceColumns().get(i)).getColumnName();
            String referencedColumn = target.getColumn(foreignKey.getReferencedColumns().get(i)).getColumnName();
            Object value = record.getValue(referencedColumn);
            if (value == null) {
                return 0; // a foreign key never matches NULL
            }
            criteria.put(sourceColumn, value);
            pointsAtItself = pointsAtItself && Objects.equals(record.getValue(sourceColumn), value);
        }
        
        long rows = repository.count(source.getQualifiedName(), criteria);
        return pointsAtItself ? rows - 1 : rows; // a row does not block its own delete
    }
}
