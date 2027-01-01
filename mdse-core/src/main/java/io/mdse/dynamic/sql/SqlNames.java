package io.mdse.dynamic.sql;

import io.mdse.metadata.schema.TableSchema;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Writes table and column names into SQL. A name with a hyphen, space or similar needs quotes, or the database would
 * read it as something else. Other names stay as they are, so that upper and lower case keep working the way the
 * database handles them.
 */
public class SqlNames {
    
    private static final Pattern PLAIN = Pattern.compile("[\\p{L}_][\\p{L}\\p{N}_$]*");
    
    private final DataSource dataSource;
    private volatile String quote;
    
    public SqlNames(DataSource dataSource) {
        this.dataSource = dataSource;
    }
    
    /**
     * The table with its catalog and schema.
     */
    public String table(TableSchema schema) {
        List<String> parts = Stream.of(schema.getCatalogName(), schema.getSchemaName(), schema.getTableName())
                .filter(Objects::nonNull).toList();
        return parts.stream().allMatch(SqlNames::isPlain) ? schema.getQualifiedName()
                : join(parts.toArray(String[]::new));
    }
    
    /**
     * One of the table's columns.
     *
     * @throws RuntimeException if the table has no such column
     */
    public String column(TableSchema schema, String name) {
        // A quoted name has to match the case that the database uses
        return isPlain(name) ? name : quoted(schema.getColumn(name).getColumnName());
    }
    
    /**
     * The parts that aren't null, with dots in between.
     */
    public String join(String... parts) {
        return Arrays.stream(parts).filter(Objects::nonNull)
                .map(part -> isPlain(part) ? part : quoted(part))
                .collect(Collectors.joining("."));
    }
    
    private static boolean isPlain(String name) {
        return PLAIN.matcher(name).matches();
    }
    
    private String quoted(String name) {
        String q = quote();
        return q.isBlank() ? name : q + name.replace(q, q + q) + q; // blank if the database has no quotes
    }
    
    private String quote() {
        if (quote == null) {
            try (Connection connection = dataSource.getConnection()) {
                quote = connection.getMetaData().getIdentifierQuoteString();
            } catch (SQLException e) {
                throw new IllegalStateException("Could not find out how the database quotes names", e);
            }
        }
        return quote;
    }
}
