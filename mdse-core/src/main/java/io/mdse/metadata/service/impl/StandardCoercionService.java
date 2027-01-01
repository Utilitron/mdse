package io.mdse.metadata.service.impl;

import io.mdse.metadata.schema.ColumnSchema;
import io.mdse.metadata.schema.TableSchema;
import io.mdse.metadata.exception.CoercionException;
import io.mdse.metadata.service.CoercionService;
import io.mdse.metadata.coercion.TypeCoercer;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.Blob;
import java.sql.Clob;
import java.sql.SQLException;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Standard implementation of CoercionService.
 *
 * Handles common type conversions:
 * - String to primitives
 * - String to temporal types
 * - Numeric conversions
 * - Database types to Java types
 */
public class StandardCoercionService implements CoercionService {
    
    private final Map<String, TypeCoercer> coercers = new ConcurrentHashMap<>();
    
    public StandardCoercionService() {
        registerBuiltInCoercers();
    }
    
    @Override
    public <T> T coerce(Object value, Class<T> targetType) throws CoercionException {
        if (value == null) {
            return null;
        }
        
        if (targetType.isInstance(value)) {
            return targetType.cast(value);
        }
        
        // Try registered coercer
        TypeCoercer coercer = coercers.get(targetType.getName());
        if (coercer != null) {
            return targetType.cast(coercer.coerce(value, null));
        }
        
        // Fallback to basic conversions
        return performBasicCoercion(value, targetType);
    }
    
    @Override
    public Object coerce(Object value, ColumnSchema column) throws CoercionException {
        if (value == null) {
            return null;
        }
        
        if (column == null) {
            return value; // No type info, return as-is
        }
        
        String javaTypeName = column.getJavaTypeName();
        if (javaTypeName == null) {
            return value; // No type info, return as-is
        }
        
        // Try registered coercer
        TypeCoercer coercer = coercers.get(javaTypeName);
        if (coercer != null) {
            return coercer.coerce(value, column);
        }
        
        // Fallback to class-based coercion
        try {
            Class<?> targetType = Class.forName(javaTypeName);
            return coerce(value, targetType);
        } catch (ClassNotFoundException e) {
            throw new CoercionException("Unknown target type: " + javaTypeName, e);
        }
    }
    
    @Override
    public Map<String, Object> coerceAll(Map<String, Object> values, TableSchema schema)
            throws CoercionException {
        
        Map<String, Object> coerced = new HashMap<>();
        
        for (ColumnSchema column : schema.getColumns()) {
            String columnName = column.getColumnName();
            
            if (values.containsKey(columnName)) {
                Object rawValue = values.get(columnName);
                Object coercedValue = coerce(rawValue, column);
                coerced.put(columnName, coercedValue);
            }
        }
        
        return coerced;
    }
    
    @Override
    public boolean canCoerce(Object value, ColumnSchema column) {
        if (value == null) {
            return true;
        }
        
        try {
            coerce(value, column);
            return true;
        } catch (CoercionException e) {
            return false;
        }
    }
    
    @Override
    public void registerCoercer(String javaTypeName, TypeCoercer coercer) {
        coercers.put(javaTypeName, coercer);
    }
    
    private void registerBuiltInCoercers() {
        // String
        registerCoercer("java.lang.String", this::coerceToString);
        
        // Small integers, which JDBC drivers return as Integer
        registerCoercer("java.lang.Short", (value, column) -> (short) toWholeNumber(value, "Short", Short.MIN_VALUE, Short.MAX_VALUE));
        registerCoercer("java.lang.Byte", (value, column) -> (byte) toWholeNumber(value, "Byte", Byte.MIN_VALUE, Byte.MAX_VALUE));
        
        // Integers
        registerCoercer("java.lang.Integer", this::coerceToInteger);
        registerCoercer("int", this::coerceToInteger);
        
        // Longs
        registerCoercer("java.lang.Long", this::coerceToLong);
        registerCoercer("long", this::coerceToLong);
        
        // Doubles
        registerCoercer("java.lang.Double", this::coerceToDouble);
        registerCoercer("double", this::coerceToDouble);
        
        // Floats
        registerCoercer("java.lang.Float", (value, column) ->
                value instanceof Float ? value : ((Double) coerceToDouble(value, column)).floatValue());
        
        // Booleans
        registerCoercer("java.lang.Boolean", this::coerceToBoolean);
        registerCoercer("boolean", this::coerceToBoolean);
        
        // BigDecimal
        registerCoercer("java.math.BigDecimal", this::coerceToBigDecimal);
        
        // LocalDate
        registerCoercer("java.time.LocalDate", this::coerceToLocalDate);
        
        // LocalDateTime
        registerCoercer("java.time.LocalDateTime", this::coerceToLocalDateTime);
        
        // Date, which is what JDBC reports for a DATE column
        registerCoercer("java.sql.Date", this::coerceToSqlDate);
        
        // Time
        registerCoercer("java.sql.Time", this::coerceToSqlTime);
        
        // Timestamp
        registerCoercer("java.sql.Timestamp", this::coerceToTimestamp);
        
        // UUID
        registerCoercer("java.util.UUID", this::coerceToUuid);
        
        // Binary data
        registerCoercer("[B", this::coerceToBytes);
    }
    
    private Object coerceToInteger(Object value, ColumnSchema column) {
        return (int) toWholeNumber(value, "Integer", Integer.MIN_VALUE, Integer.MAX_VALUE);
    }
    
    private Object coerceToLong(Object value, ColumnSchema column) {
        return toWholeNumber(value, "Long", Long.MIN_VALUE, Long.MAX_VALUE);
    }
    
    /** Rejects numbers that don't fit. Cut off, an id could become the id of another row. */
    private static long toWholeNumber(Object value, String type, long min, long max) {
        if (!(value instanceof Number) && !(value instanceof String)) {
            throw new CoercionException("Cannot coerce " + value.getClass() + " to " + type);
        }
        try {
            long number = value instanceof String str
                    ? Long.parseLong(str.trim())
                    : new BigDecimal(value.toString()).longValueExact();
            if (number >= min && number <= max) {
                return number;
            }
        } catch (ArithmeticException | NumberFormatException e) {
            throw new CoercionException("Cannot convert '" + value + "' to " + type, e);
        }
        throw new CoercionException("Cannot convert '" + value + "' to " + type);
    }
    
    private Object coerceToString(Object value, ColumnSchema column) {
        if (value instanceof Clob clob) {
            try {
                return clob.getSubString(1, Math.toIntExact(clob.length()));
            } catch (SQLException e) {
                throw new CoercionException("Cannot read the text", e);
            }
        }
        return String.valueOf(value);
    }
    
    private Object coerceToBytes(Object value, ColumnSchema column) {
        if (value instanceof byte[]) {
            return value;
        }
        if (value instanceof Blob blob) {
            try {
                return blob.getBytes(1, Math.toIntExact(blob.length()));
            } catch (SQLException e) {
                throw new CoercionException("Cannot read the binary data", e);
            }
        }
        throw new CoercionException("Cannot coerce " + value.getClass() + " to byte[]");
    }
    
    private Object coerceToUuid(Object value, ColumnSchema column) {
        if (value instanceof UUID) {
            return value;
        }
        try {
            return UUID.fromString(value.toString().trim());
        } catch (IllegalArgumentException e) {
            throw new CoercionException("Cannot convert '" + value + "' to UUID", e);
        }
    }
    
    private Object coerceToSqlTime(Object value, ColumnSchema column) {
        if (value instanceof Time) {
            return value;
        }
        if (value instanceof LocalTime time) {
            return Time.valueOf(time);
        }
        if (value instanceof String str) {
            try {
                return Time.valueOf(LocalTime.parse(str.trim()));
            } catch (DateTimeParseException e) {
                throw new CoercionException("Cannot convert '" + str + "' to Time", e);
            }
        }
        throw new CoercionException("Cannot coerce " + value.getClass() + " to Time");
    }
    
    private Object coerceToDouble(Object value, ColumnSchema column) {
        if (value instanceof Number num) {
            return num.doubleValue();
        }
        if (value instanceof String str) {
            try {
                return Double.parseDouble(str.trim());
            } catch (NumberFormatException e) {
                throw new CoercionException("Cannot convert '" + str + "' to Double", e);
            }
        }
        throw new CoercionException("Cannot coerce " + value.getClass() + " to Double");
    }
    
    private Object coerceToBoolean(Object value, ColumnSchema column) {
        if (value instanceof Boolean) {
            return value;
        }
        if (value instanceof Number num) {
            return num.intValue() != 0;
        }
        if (value instanceof String str) {
            String lower = str.trim().toLowerCase();
            if ("true".equals(lower) || "1".equals(lower) || "yes".equals(lower)) {
                return true;
            }
            if ("false".equals(lower) || "0".equals(lower) || "no".equals(lower)) {
                return false;
            }
            throw new CoercionException("Cannot convert '" + str + "' to Boolean");
        }
        throw new CoercionException("Cannot coerce " + value.getClass() + " to Boolean");
    }
    
    private Object coerceToBigDecimal(Object value, ColumnSchema column) {
        if (value instanceof BigDecimal) {
            return value;
        }
        if (value instanceof BigInteger integer) {
            return new BigDecimal(integer);
        }
        if (value instanceof Long || value instanceof Integer || value instanceof Short || value instanceof Byte) {
            return BigDecimal.valueOf(((Number) value).longValue()); // a double has too few digits for a large long
        }
        if (value instanceof Number num) {
            return BigDecimal.valueOf(num.doubleValue());
        }
        if (value instanceof String str) {
            try {
                return new BigDecimal(str.trim());
            } catch (NumberFormatException e) {
                throw new CoercionException("Cannot convert '" + str + "' to BigDecimal", e);
            }
        }
        throw new CoercionException("Cannot coerce " + value.getClass() + " to BigDecimal");
    }
    
    private Object coerceToLocalDate(Object value, ColumnSchema column) {
        if (value instanceof LocalDate) {
            return value;
        }
        if (value instanceof java.sql.Date sqlDate) {
            return sqlDate.toLocalDate();
        }
        if (value instanceof String str) {
            try {
                return LocalDate.parse(str.trim());
            } catch (DateTimeParseException e) {
                throw new CoercionException("Cannot convert '" + str + "' to LocalDate", e);
            }
        }
        throw new CoercionException("Cannot coerce " + value.getClass() + " to LocalDate");
    }
    
    private Object coerceToSqlDate(Object value, ColumnSchema column) {
        if (value instanceof java.sql.Date) {
            return value;
        }
        if (value instanceof Timestamp timestamp) {
            return java.sql.Date.valueOf(timestamp.toLocalDateTime().toLocalDate());
        }
        return java.sql.Date.valueOf((LocalDate) coerceToLocalDate(value, column));
    }
    
    private Object coerceToLocalDateTime(Object value, ColumnSchema column) {
        if (value instanceof LocalDateTime) {
            return value;
        }
        if (value instanceof Timestamp timestamp) {
            return timestamp.toLocalDateTime();
        }
        if (value instanceof String str) {
            try {
                return LocalDateTime.parse(str.trim());
            } catch (DateTimeParseException e) {
                throw new CoercionException("Cannot convert '" + str + "' to LocalDateTime", e);
            }
        }
        throw new CoercionException("Cannot coerce " + value.getClass() + " to LocalDateTime");
    }
    
    private Object coerceToTimestamp(Object value, ColumnSchema column) {
        if (value instanceof Timestamp) {
            return value;
        }
        if (value instanceof LocalDateTime ldt) {
            return Timestamp.valueOf(ldt);
        }
        if (value instanceof java.util.Date date) {
            return new Timestamp(date.getTime());
        }
        if (value instanceof String str) {
            try {
                String text = str.trim();
                return text.indexOf('T') > 0 ? Timestamp.valueOf(LocalDateTime.parse(text)) : Timestamp.valueOf(text);
            } catch (IllegalArgumentException | DateTimeParseException e) {
                throw new CoercionException("Cannot convert '" + str + "' to Timestamp", e);
            }
        }
        throw new CoercionException("Cannot coerce " + value.getClass() + " to Timestamp");
    }
    
    @SuppressWarnings("unchecked")
    private <T> T performBasicCoercion(Object value, Class<T> targetType) throws CoercionException {
        // String conversion
        if (targetType == String.class) {
            return (T) String.valueOf(value);
        }
        
        // Already correct type
        if (targetType.isInstance(value)) {
            return (T) value;
        }
        
        throw new CoercionException("No coercer registered for type: " + targetType.getName() + " (value type: " + value.getClass().getName() + ")"
        );
    }
}
