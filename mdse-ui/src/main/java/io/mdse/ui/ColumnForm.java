package io.mdse.ui;

import lombok.Data;

/** What someone fills in to add a column. */
@Data
public class ColumnForm {
    private String columnName;
    private String sqlType;
    private Integer size;
    private Integer scale;
    private boolean primaryKey;
    private boolean nullable;
    private boolean autoIncrement;
    private String defaultValue;
    private String comment;
}
