package io.mdse.ui;

import io.mdse.metadata.introspection.IntrospectionConfig;
import io.mdse.metadata.introspection.JdbcSchemaIntrospector;
import io.mdse.metadata.schema.ColumnSchema;
import io.mdse.metadata.schema.PrimaryKeySchema;
import io.mdse.metadata.schema.TableSchema;
import io.mdse.metadata.schema.TableType;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Keeps the designed tables of each workspace.
 */
@Service
@Transactional
@RequiredArgsConstructor
public class DesignService {
    
    private static final Pattern NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]{0,62}");
    
    private final TableDesignRepository designs;
    private final ColumnTemplateRegistry templates;
    private final UiSettings settings;
    
    public record ImportResult(int imported, int skipped) {
    }
    
    @Transactional(readOnly = true)
    public List<TableSchema> list(String workspaceId) {
        return designs.findByWorkspaceIdOrderByTableName(workspaceId).stream().map(TableDesign::getSchema).toList();
    }
    
    @Transactional(readOnly = true)
    public TableSchema get(String workspaceId, String tableName) {
        return find(workspaceId, tableName).getSchema();
    }
    
    public TableSchema createTable(String workspaceId, String tableName, String schemaName, String description) {
        String name = requireName(tableName);
        boolean taken = list(workspaceId).stream().anyMatch(table -> table.getTableName().equalsIgnoreCase(name));
        if (taken) {
            throw new DesignException("There is already a table named " + name);
        }
        TableSchema table = TableSchema.builder()
                .id(UUID.randomUUID())
                .tableName(name)
                .schemaName(isBlank(schemaName) ? null : requireName(schemaName))
                .tableType(TableType.TABLE)
                .description(isBlank(description) ? null : description.strip())
                .build();
        return designs.save(new TableDesign(workspaceId, table)).getSchema();
    }
    
    public void deleteTable(String workspaceId, String tableName) {
        designs.delete(find(workspaceId, tableName));
    }
    
    public TableSchema addColumn(String workspaceId, String tableName, ColumnForm form) {
        TableDesign design = find(workspaceId, tableName);
        String name = requireName(form.getColumnName());
        if (design.getSchema().findColumn(name).isPresent()) {
            throw new DesignException("There is already a column named " + name);
        }
        if (form.getSize() != null && form.getSize() < 1 || form.getScale() != null && form.getScale() < 0) {
            throw new DesignException("The size must be at least 1, and the scale can't be negative");
        }
        List<ColumnSchema> columns = new ArrayList<>(design.getSchema().getColumns());
        columns.add(column(name, SqlType.of(form.getSqlType()), form.getSize(), form.getScale(), form.isPrimaryKey(),
                form.isNullable(), form.isAutoIncrement(), form.getDefaultValue(), form.getComment()));
        return saveColumns(design, columns);
    }
    
    public TableSchema deleteColumn(String workspaceId, String tableName, String columnName) {
        TableDesign design = find(workspaceId, tableName);
        List<ColumnSchema> columns = new ArrayList<>(design.getSchema().getColumns());
        if (!columns.removeIf(column -> column.getColumnName().equals(columnName))) {
            throw new DesignException("There is no column named " + columnName);
        }
        design.setSchema(withoutKeysOn(design.getSchema(), columnName));
        return saveColumns(design, columns);
    }
    
    /** @return how many columns were new to the table */
    public int applyTemplate(String workspaceId, String tableName, String templateName) {
        ColumnTemplate chosen = templates.get(templateName)
                .orElseThrow(() -> new DesignException("There is no template named " + templateName));
        TableDesign design = find(workspaceId, tableName);
        List<ColumnSchema> columns = new ArrayList<>(design.getSchema().getColumns());
        int before = columns.size();
        for (ColumnTemplate template : templates.expand(chosen)) {
            if (design.getSchema().findColumn(template.getColumnName()).isEmpty()) {
                columns.add(column(template.getColumnName(), SqlType.of(template.getSqlType()), template.getSize(),
                        template.getScale(), template.isPrimaryKey(), template.isNullable(),
                        template.isAutoIncrement(), template.getDefaultValue(), template.getComment()));
            }
        }
        saveColumns(design, columns);
        return columns.size() - before;
    }
    
    /** Copies the structure of tables from the database in the settings. Tables that are already here stay as they are. */
    public ImportResult importTables(String workspaceId, String namePattern) {
        UiSettings.Database from = settings.importFrom();
        if (!from.isSet()) {
            throw new DesignException("Set MDSE_UI_IMPORT_URL to the database first, then start mdse-ui again");
        }
        var config = IntrospectionConfig.builder();
        if (!isBlank(namePattern)) {
            config.tableNamePattern(namePattern.strip());
        }
        Collection<TableSchema> tables;
        try {
            tables = new JdbcSchemaIntrospector(
                    new DriverManagerDataSource(from.url(), from.username(), from.password()), config.build())
                    .introspectAll();
        } catch (RuntimeException e) {
            throw new DesignException("Couldn't read " + from.displayName() + ": " + rootMessage(e));
        }
        int imported = 0;
        for (TableSchema table : tables) {
            if (!designs.existsById(TableDesign.idOf(workspaceId, table.getTableName()))) {
                designs.save(new TableDesign(workspaceId, table));
                imported++;
            }
        }
        return new ImportResult(imported, tables.size() - imported);
    }
    
    private TableDesign find(String workspaceId, String tableName) {
        return designs.findById(TableDesign.idOf(workspaceId, tableName))
                .orElseThrow(() -> new NotFoundException("There is no table named " + tableName));
    }
    
    /** Numbers the columns again, and makes the primary key follow the columns that are marked as such. */
    private TableSchema saveColumns(TableDesign design, List<ColumnSchema> columns) {
        List<ColumnSchema> numbered = new ArrayList<>();
        for (ColumnSchema column : columns) {
            numbered.add(column.toBuilder().ordinalPosition(numbered.size() + 1).build());
        }
        List<String> keys = numbered.stream().filter(ColumnSchema::isPrimaryKey)
                .map(ColumnSchema::getColumnName).toList();
        PrimaryKeySchema old = design.getSchema().getPrimaryKey();
        boolean sameKey = old != null && List.copyOf(old.getColumnNames()).equals(keys);
        design.setSchema(design.getSchema().toBuilder().clearColumns().columns(numbered)
                .primaryKey(keys.isEmpty() ? null : sameKey ? old
                        : PrimaryKeySchema.builder().id(UUID.randomUUID()).columnNames(keys).build())
                .build());
        return designs.save(design).getSchema();
    }
    
    /** Foreign keys, indexes and unique constraints can't outlive a column they use. */
    private static TableSchema withoutKeysOn(TableSchema table, String column) {
        return table.toBuilder()
                .clearForeignKeys().foreignKeys(table.getForeignKeys().stream()
                        .filter(key -> !key.getSourceColumns().contains(column)).toList())
                .clearIndexes().indexes(table.getIndexes().stream()
                        .filter(index -> !index.getColumnNames().contains(column)).toList())
                .clearUniqueConstraints().uniqueConstraints(table.getUniqueConstraints().stream()
                        .filter(unique -> !unique.getColumnNames().contains(column)).toList())
                .build();
    }
    
    private static ColumnSchema column(String name, SqlType type, Integer size, Integer scale, boolean primaryKey,
                                       boolean nullable, boolean autoIncrement, String defaultValue, String comment) {
        return ColumnSchema.builder()
                .id(UUID.randomUUID())
                .columnName(name)
                .fieldName(toCamelCase(name))
                .sqlType(type.jdbcType())
                .dbTypeName(type.name())
                .columnSize(size)
                .maxLength(type == SqlType.VARCHAR ? size : null)
                .precision(type == SqlType.DECIMAL ? size : null)
                .scale(scale)
                .javaTypeName(type.javaType())
                .primaryKey(primaryKey)
                .nullable(nullable && !primaryKey)
                .autoIncrement(autoIncrement)
                .defaultValue(isBlank(defaultValue) ? null : defaultValue.strip())
                .description(isBlank(comment) ? null : comment.strip())
                .build();
    }
    
    private static String requireName(String name) {
        if (name == null || !NAME.matcher(name.strip()).matches()) {
            throw new DesignException("A name has only letters, digits and _, and doesn't start with a digit");
        }
        return name.strip();
    }
    
    private static String toCamelCase(String name) {
        StringBuilder result = new StringBuilder();
        for (String part : name.toLowerCase().split("_+")) {
            if (!part.isEmpty()) {
                result.append(result.isEmpty() ? part : Character.toUpperCase(part.charAt(0)) + part.substring(1));
            }
        }
        return result.isEmpty() ? name : result.toString();
    }
    
    private static boolean isBlank(String text) {
        return text == null || text.isBlank();
    }
    
    private static String rootMessage(Throwable e) {
        while (e.getCause() != null) {
            e = e.getCause();
        }
        return e.getMessage();
    }
}
