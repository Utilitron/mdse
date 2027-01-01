package io.mdse.generation.descriptor;

import io.mdse.metadata.schema.ForeignKeySchema;
import io.mdse.metadata.schema.ReferentialAction;
import io.mdse.metadata.schema.RelationshipCardinality;
import io.mdse.metadata.schema.TableSchema;

import lombok.Builder;
import lombok.Singular;
import lombok.Value;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Complete entity descriptor for code generation.
 * Generator-neutral representation of a table as a Java entity.
 *
 * This is the single source of truth for code generators.
 * All generators (JPA, jOOQ, MyBatis, etc.) consume this.
 */
@Value
@Builder(toBuilder = true)
public class EntityDescriptor {
    
    /**
     * Package name for generated class
     * Example: "io.mdse.generated.entities"
     */
    String packageName;
    
    /**
     * Simple class name (no package)
     * Example: "User", "OrderItem"
     */
    String className;
    
    /**
     * Fully qualified class name
     * Example: "io.mdse.generated.entities.User"
     */
    String fullyQualifiedName;
    
    /**
     * Database table name
     */
    String tableName;
    
    /**
     * Database schema name
     */
    String schemaName;
    
    /**
     * Database catalog name
     */
    String catalogName;
    
    /**
     * All fields in this entity
     */
    @Singular
    List<FieldDescriptor> fields;
    
    /**
     * All relationships (foreign keys)
     */
    @Singular
    List<RelationshipDescriptor> relationships;
    
    /**
     * SHA-256 hash of the source schema
     * Used for drift detection and regeneration decisions
     */
    String schemaHash;
    
    /**
     * Table description/comment
     */
    String description;
    
    /**
     * Source table schema
     */
    TableSchema sourceSchema;
    
    /**
     * Get primary key fields
     */
    public List<FieldDescriptor> getPrimaryKeyFields() {
        return fields.stream()
                .filter(FieldDescriptor::isPrimaryKey)
                .toList();
    }
    
    /**
     * Get non-primary key fields
     */
    public List<FieldDescriptor> getNonKeyFields() {
        return fields.stream()
                .filter(f -> !f.isPrimaryKey())
                .toList();
    }
    
    /**
     * Get generated fields (auto-increment, sequences)
     */
    public List<FieldDescriptor> getGeneratedFields() {
        return fields.stream()
                .filter(FieldDescriptor::isGenerated)
                .toList();
    }
    
    /**
     * Get required (non-nullable) fields
     */
    public List<FieldDescriptor> getRequiredFields() {
        return fields.stream()
                .filter(f -> !f.isNullable() && !f.isGenerated())
                .toList();
    }
    
    /**
     * Get ManyToOne relationships (belongs-to)
     */
    public List<RelationshipDescriptor> getManyToOneRelationships() {
        return relationships.stream()
                .filter(RelationshipDescriptor::isManyToOne)
                .toList();
    }
    
    /**
     * Get OneToMany relationships (has-many)
     */
    public List<RelationshipDescriptor> getOneToManyRelationships() {
        return relationships.stream()
                .filter(RelationshipDescriptor::isOneToMany)
                .toList();
    }
    
    /**
     * Check if this entity has a composite primary key
     */
    public boolean hasCompositePrimaryKey() {
        return getPrimaryKeyFields().size() > 1;
    }
    
    /**
     * Check if this entity has any relationships
     */
    public boolean hasRelationships() {
        return !relationships.isEmpty();
    }
    
    /**
     * Get all imports needed for this entity
     */
    public List<String> getRequiredImports() {
        return fields.stream()
                .map(FieldDescriptor::getType)
                .filter(type -> type.contains(".") && !type.startsWith("java.lang"))
                .distinct()
                .sorted()
                .toList();
    }
    
    /**
     * Build EntityDescriptor from TableSchema
     */
    public static EntityDescriptor from(TableSchema schema, String packageName) {
        String className = JavaNames.type(schema.getTableName());
        List<FieldDescriptor> fields = schema.getColumns().stream().map(FieldDescriptor::from).toList();
        
        return EntityDescriptor.builder()
                .packageName(packageName)
                .className(className)
                .fullyQualifiedName(packageName + "." + className)
                .tableName(schema.getTableName())
                .schemaName(schema.getSchemaName())
                .catalogName(schema.getCatalogName())
                .fields(fields)
                .relationships(schema.getForeignKeys() != null
                        ? buildRelationships(schema.getForeignKeys(), fields, packageName)
                        : List.of())
                .schemaHash(computeSchemaHash(schema))
                .description(schema.getDescription())
                .sourceSchema(schema)
                .build();
    }
    
    /**
     * Build relationship descriptors, each with a field name of its own. Two foreign keys to one table,
     * such as created_by and updated_by, are named after their columns.
     */
    private static List<RelationshipDescriptor> buildRelationships(
            List<ForeignKeySchema> foreignKeys, List<FieldDescriptor> fields, String packageName) {
        
        Set<String> used = fields.stream().map(FieldDescriptor::getName).collect(Collectors.toCollection(HashSet::new));
        List<RelationshipDescriptor> relationships = new ArrayList<>();
        for (ForeignKeySchema fk : foreignKeys) {
            boolean onlyOne = foreignKeys.stream()
                    .filter(other -> other.getReferencedTable().equalsIgnoreCase(fk.getReferencedTable())).count() == 1;
            String base = onlyOne || fk.getSourceColumns().size() != 1
                    ? toFieldName(fk.getReferencedTable())
                    : JavaNames.field(fk.getSourceColumns().get(0).replaceFirst("(?i)_id$", ""));
            String name = base;
            for (int i = 1; !used.add(name); i++) {
                name = base + "Ref" + (i == 1 ? "" : i);
            }
            relationships.add(buildRelationship(fk, name, packageName));
        }
        return relationships;
    }
    
    private static RelationshipDescriptor buildRelationship(
            ForeignKeySchema fk, String fieldName, String packageName) {
        
        String targetClassName = JavaNames.type(fk.getReferencedTable());
        
        return RelationshipDescriptor.builder()
                .name(fieldName)
                .targetEntity(targetClassName)
                .targetEntityFqn(packageName + "." + targetClassName)
                .cardinality(RelationshipCardinality.MANY_TO_ONE) // Most common
                .bidirectional(false) // Will be determined by graph analysis
                .joinColumns(fk.getSourceColumns())
                .referencedColumns(fk.getReferencedColumns())
                .deleteAction(mapReferentialAction(fk.getDeleteRule()))
                .updateAction(mapReferentialAction(fk.getUpdateRule()))
                .owningSide(true)
                .sourceForeignKey(fk)
                .build();
    }
    
    private static String toFieldName(String tableName) {
        String className = JavaNames.type(tableName);
        return JavaNames.field(Character.toLowerCase(className.charAt(0)) + className.substring(1));
    }
    
    private static ReferentialAction mapReferentialAction(ReferentialAction action) {
        if (action == null) {
            return ReferentialAction.NO_ACTION;
        }
        
        return switch (action) {
            case CASCADE -> ReferentialAction.CASCADE;
            case SET_NULL -> ReferentialAction.SET_NULL;
            case SET_DEFAULT -> ReferentialAction.SET_DEFAULT;
            case RESTRICT -> ReferentialAction.RESTRICT;
            case NO_ACTION -> ReferentialAction.NO_ACTION;
        };
    }
    
    /**
     * Compute SHA-256 hash of schema for drift detection
     */
    private static String computeSchemaHash(TableSchema schema) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            
            // Include table structure in hash
            StringBuilder hashInput = new StringBuilder();
            hashInput.append(schema.getTableName()).append("|");
            
            // Columns (name, type, constraints)
            for (var column : schema.getColumns()) {
                hashInput.append(column.getColumnName()).append(":")
                        .append(column.getSqlType()).append(":")
                        .append(column.isNullable()).append(":")
                        .append(column.isPrimaryKey()).append("|");
            }
            
            // Foreign keys
            if (schema.getForeignKeys() != null) {
                for (var fk : schema.getForeignKeys()) {
                    hashInput.append(fk.getConstraintName()).append(":")
                            .append(fk.getReferencedTable()).append("|");
                }
            }
            
            byte[] hash = digest.digest(hashInput.toString().getBytes(StandardCharsets.UTF_8));
            
            // Convert to hex string
            StringBuilder hexString = new StringBuilder();
            for (byte b : hash) {
                String hex = Integer.toHexString(0xff & b);
                if (hex.length() == 1) hexString.append('0');
                hexString.append(hex);
            }
            
            return hexString.toString();
            
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException("SHA-256 not available", e);
        }
    }
}

