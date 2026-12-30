package io.mdse.ui;

import io.mdse.metadata.schema.TableSchema;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/** A designed table, stored as JSON. */
@Entity
@Table(name = "user_table_schema")
@Getter @Setter
@NoArgsConstructor
public class TableDesign {
    
    /** The workspace and the table name, joined with a colon. */
    @Id
    private String id;
    
    @Column(nullable = false)
    private String workspaceId;
    
    @Column(nullable = false)
    private String tableName;
    
    @Convert(converter = TableSchemaJsonConverter.class)
    @Column(columnDefinition = "TEXT", nullable = false)
    private TableSchema schema;
    
    @Column(nullable = false)
    private LocalDateTime createdAt;
    
    @Column(nullable = false)
    private LocalDateTime updatedAt;
    
    public TableDesign(String workspaceId, TableSchema schema) {
        this.id = idOf(workspaceId, schema.getTableName());
        this.workspaceId = workspaceId;
        this.tableName = schema.getTableName();
        this.schema = schema;
    }
    
    static String idOf(String workspaceId, String tableName) {
        return workspaceId + ":" + tableName;
    }
    
    @PrePersist
    void onCreate() {
        createdAt = LocalDateTime.now();
        updatedAt = createdAt;
    }
    
    @PreUpdate
    void onUpdate() {
        updatedAt = LocalDateTime.now();
    }
}
