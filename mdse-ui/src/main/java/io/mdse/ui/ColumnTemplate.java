package io.mdse.ui;

import lombok.Builder;
import lombok.Value;

/**
 * Template for commonly used columns (audit fields, IDs, etc.)
 * Can be applied to tables with a single click.
 */
@Value
@Builder
public class ColumnTemplate {
    
    String name;
    String description;
    String category; // AUDIT, IDENTITY, TIMESTAMP, etc.
    
    // Column properties
    String columnName;
    String sqlType;
    Integer size;
    Integer scale;
    boolean primaryKey;
    boolean nullable;
    boolean autoIncrement;
    String defaultValue;
    String comment;
    
    // For composite templates (e.g., "Full Audit Trail" = created_at + created_by + updated_at + updated_by)
    boolean composite;
    String[] childTemplateNames;
}
