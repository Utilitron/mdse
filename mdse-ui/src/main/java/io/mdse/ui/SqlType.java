package io.mdse.ui;

import java.sql.Types;

/** The column types to choose from. */
public enum SqlType {
    
    VARCHAR(Types.VARCHAR, "java.lang.String"),
    TEXT(Types.LONGVARCHAR, "java.lang.String"),
    INTEGER(Types.INTEGER, "java.lang.Integer"),
    BIGINT(Types.BIGINT, "java.lang.Long"),
    DECIMAL(Types.DECIMAL, "java.math.BigDecimal"),
    DATE(Types.DATE, "java.time.LocalDate"),
    TIME(Types.TIME, "java.time.LocalTime"),
    TIMESTAMP(Types.TIMESTAMP, "java.time.LocalDateTime"),
    BOOLEAN(Types.BOOLEAN, "java.lang.Boolean"),
    BLOB(Types.BLOB, "byte[]");
    
    private final int jdbcType;
    private final String javaType;
    
    SqlType(int jdbcType, String javaType) {
        this.jdbcType = jdbcType;
        this.javaType = javaType;
    }
    
    public int jdbcType() {
        return jdbcType;
    }
    
    public String javaType() {
        return javaType;
    }
    
    static SqlType of(String name) {
        for (SqlType type : values()) {
            if (type.name().equals(name)) {
                return type;
            }
        }
        throw new DesignException("Choose a type for the column");
    }
}
