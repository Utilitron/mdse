package io.mdse.ui;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Registry of pre-defined column templates for common use cases.
 */
@Component
public class ColumnTemplateRegistry {
    
    private final Map<String, ColumnTemplate> templates = new LinkedHashMap<>();
    
    public ColumnTemplateRegistry() {
        initializeDefaultTemplates();
    }
    
    private void initializeDefaultTemplates() {
        // Identity / primary keys
        register(ColumnTemplate.builder()
                .name("id_bigint")
                .description("Auto-incrementing BIGINT primary key")
                .category("IDENTITY")
                .columnName("id")
                .sqlType("BIGINT")
                .primaryKey(true)
                .nullable(false)
                .autoIncrement(true)
                .comment("Primary key")
                .build());
        
        register(ColumnTemplate.builder()
                .name("id_uuid")
                .description("UUID primary key")
                .category("IDENTITY")
                .columnName("id")
                .sqlType("VARCHAR")
                .size(36)
                .primaryKey(true)
                .nullable(false)
                .comment("UUID primary key")
                .build());
        
        register(ColumnTemplate.builder()
                .name("id_integer")
                .description("Auto-incrementing INTEGER primary key")
                .category("IDENTITY")
                .columnName("id")
                .sqlType("INTEGER")
                .primaryKey(true)
                .nullable(false)
                .autoIncrement(true)
                .comment("Primary key")
                .build());
        
        // Audit timestamps
        register(ColumnTemplate.builder()
                .name("created_at")
                .description("Creation timestamp")
                .category("AUDIT")
                .columnName("created_at")
                .sqlType("TIMESTAMP")
                .nullable(false)
                .defaultValue("CURRENT_TIMESTAMP")
                .comment("Record creation timestamp")
                .build());
        
        register(ColumnTemplate.builder()
                .name("updated_at")
                .description("Last update timestamp")
                .category("AUDIT")
                .columnName("updated_at")
                .sqlType("TIMESTAMP")
                .nullable(false)
                .defaultValue("CURRENT_TIMESTAMP")
                .comment("Last update timestamp")
                .build());
        
        register(ColumnTemplate.builder()
                .name("deleted_at")
                .description("Soft delete timestamp (null = not deleted)")
                .category("AUDIT")
                .columnName("deleted_at")
                .sqlType("TIMESTAMP")
                .nullable(true)
                .comment("Soft delete timestamp")
                .build());
        
        // Audit user tracking
        register(ColumnTemplate.builder()
                .name("created_by")
                .description("User who created the record")
                .category("AUDIT")
                .columnName("created_by")
                .sqlType("VARCHAR")
                .size(255)
                .nullable(true)
                .comment("User who created the record")
                .build());
        
        register(ColumnTemplate.builder()
                .name("updated_by")
                .description("User who last updated the record")
                .category("AUDIT")
                .columnName("updated_by")
                .sqlType("VARCHAR")
                .size(255)
                .nullable(true)
                .comment("User who last updated the record")
                .build());
        
        register(ColumnTemplate.builder()
                .name("deleted_by")
                .description("User who soft-deleted the record")
                .category("AUDIT")
                .columnName("deleted_by")
                .sqlType("VARCHAR")
                .size(255)
                .nullable(true)
                .comment("User who deleted the record")
                .build());
        
        // Version / concurrency
        register(ColumnTemplate.builder()
                .name("version")
                .description("Optimistic locking version")
                .category("CONCURRENCY")
                .columnName("version")
                .sqlType("INTEGER")
                .nullable(false)
                .defaultValue("0")
                .comment("Optimistic lock version")
                .build());
        
        // Soft delete
        register(ColumnTemplate.builder()
                .name("is_deleted")
                .description("Soft delete flag (false = active)")
                .category("SOFT_DELETE")
                .columnName("is_deleted")
                .sqlType("BOOLEAN")
                .nullable(false)
                .defaultValue("false")
                .comment("Soft delete flag")
                .build());
        
        // Common fields
        register(ColumnTemplate.builder()
                .name("name")
                .description("Name field (VARCHAR 255)")
                .category("COMMON")
                .columnName("name")
                .sqlType("VARCHAR")
                .size(255)
                .nullable(false)
                .comment("Name")
                .build());
        
        register(ColumnTemplate.builder()
                .name("description")
                .description("Description field (TEXT)")
                .category("COMMON")
                .columnName("description")
                .sqlType("TEXT")
                .nullable(true)
                .comment("Description")
                .build());
        
        register(ColumnTemplate.builder()
                .name("status")
                .description("Status field (VARCHAR 50)")
                .category("COMMON")
                .columnName("status")
                .sqlType("VARCHAR")
                .size(50)
                .nullable(false)
                .defaultValue("'ACTIVE'")
                .comment("Status")
                .build());
        
        register(ColumnTemplate.builder()
                .name("email")
                .description("Email address field")
                .category("COMMON")
                .columnName("email")
                .sqlType("VARCHAR")
                .size(255)
                .nullable(true)
                .comment("Email address")
                .build());
        
        // Composite templates
        register(ColumnTemplate.builder()
                .name("full_audit_trail")
                .description("Complete audit trail (created_at, created_by, updated_at, updated_by)")
                .category("COMPOSITE")
                .composite(true)
                .childTemplateNames(new String[]{"created_at", "created_by", "updated_at", "updated_by"})
                .build());
        
        register(ColumnTemplate.builder()
                .name("soft_delete_audit")
                .description("Soft delete with audit (is_deleted, deleted_at, deleted_by)")
                .category("COMPOSITE")
                .composite(true)
                .childTemplateNames(new String[]{"is_deleted", "deleted_at", "deleted_by"})
                .build());
        
        register(ColumnTemplate.builder()
                .name("timestamp_audit")
                .description("Basic timestamp audit (created_at, updated_at)")
                .category("COMPOSITE")
                .composite(true)
                .childTemplateNames(new String[]{"created_at", "updated_at"})
                .build());
    }
    
    public void register(ColumnTemplate template) {
        templates.put(template.getName(), template);
    }
    
    public Optional<ColumnTemplate> get(String name) {
        return Optional.ofNullable(templates.get(name));
    }
    
    public List<ColumnTemplate> getNonComposite() {
        return templates.values().stream()
                .filter(t -> !t.isComposite())
                .toList();
    }
    
    public List<ColumnTemplate> getComposite() {
        return templates.values().stream()
                .filter(ColumnTemplate::isComposite)
                .toList();
    }
    
    /**
     * Expand composite template into individual templates
     */
    public List<ColumnTemplate> expand(ColumnTemplate composite) {
        if (!composite.isComposite()) {
            return List.of(composite);
        }
        
        List<ColumnTemplate> expanded = new ArrayList<>();
        for (String childName : composite.getChildTemplateNames()) {
            get(childName).ifPresent(expanded::add);
        }
        return expanded;
    }
}
