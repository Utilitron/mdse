package io.mdse.dynamic.query;

import io.mdse.dynamic.exception.RepositoryException;
import io.mdse.dynamic.model.DynamicRecord;
import io.mdse.dynamic.repository.DynamicRepository;
import io.mdse.dynamic.sql.SqlNames;
import io.mdse.metadata.registry.SchemaRegistry;
import io.mdse.metadata.schema.ColumnSchema;
import io.mdse.metadata.schema.TableSchema;
import io.mdse.metadata.service.CoercionService;
import io.mdse.metadata.service.impl.StandardCoercionService;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Executes complex queries with dynamic filters, sorting, and pagination.
 * Used alongside DynamicRepository for advanced search scenarios.
 */
public class DynamicQueryExecutor {
    
    /**
     * Operators allowed in filters. The operator becomes part of the SQL text and cannot be
     * bound as a parameter, so anything outside this list is rejected.
     */
    private static final Set<String> ALLOWED_OPERATORS =
            Set.of("=", "<>", "!=", "<", "<=", ">", ">=", "LIKE", "NOT LIKE");
    
    private final DataSource dataSource;
    private final SchemaRegistry schemaRegistry;
    private final DynamicRepository repository;
    private final CoercionService coercionService;
    private final SqlNames names;
    
    /**
     * Constructor without CoercionService (for backward compatibility)
     */
    public DynamicQueryExecutor(DataSource dataSource,
                                SchemaRegistry schemaRegistry,
                                DynamicRepository repository) {
        this(dataSource, schemaRegistry, repository, new StandardCoercionService());
    }
    
    /**
     * Full constructor with CoercionService
     */
    public DynamicQueryExecutor(DataSource dataSource,
                                SchemaRegistry schemaRegistry,
                                DynamicRepository repository,
                                CoercionService coercionService) {
        this.dataSource = dataSource;
        this.schemaRegistry = schemaRegistry;
        this.repository = repository;
        this.coercionService = coercionService;
        this.names = new SqlNames(dataSource);
    }
    
    /**
     * Search a table using the given query specification.
     * Builds WHERE, ORDER BY, and LIMIT/OFFSET clauses dynamically.
     */
    public List<DynamicRecord> search(String tableName, QuerySpecification spec) {
        TableSchema schema = schemaRegistry.getRequired(tableName);
        StringBuilder sql = new StringBuilder("SELECT * FROM " + names.table(schema));
        List<Object> params = new ArrayList<>();
        
        appendWhere(sql, params, schema, spec);
        
        // ORDER BY
        if (!spec.getSorts().isEmpty()) {
            sql.append(" ORDER BY ");
            for (int i = 0; i < spec.getSorts().size(); i++) {
                if (i > 0) sql.append(", ");
                QuerySpecification.Sort sort = spec.getSorts().get(i);
                schema.getColumn(sort.field()); // throws if the table has no such column
                sql.append(names.column(schema, sort.field())).append(" ").append(sort.direction().name());
            }
        }
        
        // Pagination (LIMIT / OFFSET)
        if (spec.getPage() != null && spec.getSize() != null) {
            // Rows that sort the same have no fixed order, and could be on two pages or on none
            if (schema.hasPrimaryKey()) {
                String separator = spec.getSorts().isEmpty() ? " ORDER BY " : ", ";
                for (String key : schema.getPrimaryKey().getColumnNames()) {
                    if (spec.getSorts().stream().noneMatch(sort -> sort.field().equalsIgnoreCase(key))) {
                        sql.append(separator).append(names.column(schema, key));
                        separator = ", ";
                    }
                }
            }
            sql.append(" LIMIT ? OFFSET ?");
            params.add(spec.getSize());
            params.add((long) spec.getPage() * spec.getSize());
        }
        
        try (Connection conn = dataSource.getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql.toString())) {
            
            for (int i = 0; i < params.size(); i++) {
                stmt.setObject(i + 1, params.get(i));
            }
            
            try (ResultSet rs = stmt.executeQuery()) {
                List<DynamicRecord> results = new ArrayList<>();
                while (rs.next()) {
                    results.add(repository.mapRow(schema, rs));
                }
                return results;
            }
        } catch (SQLException e) {
            throw new RepositoryException("Query failed: " + sql, e);
        }
    }
    
    /**
     * Count matching rows using the same filters (ignores sorting and pagination).
     */
    public long count(String tableName, QuerySpecification spec) {
        TableSchema schema = schemaRegistry.getRequired(tableName);
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM " + names.table(schema));
        List<Object> params = new ArrayList<>();
        
        appendWhere(sql, params, schema, spec);
        
        try (Connection conn = dataSource.getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql.toString())) {
            
            for (int i = 0; i < params.size(); i++) {
                stmt.setObject(i + 1, params.get(i));
            }
            try (ResultSet resultSet = stmt.executeQuery()) {
                return resultSet.next() ? resultSet.getLong(1) : 0L;
            }
        } catch (SQLException e) {
            throw new RepositoryException("Count query failed: " + sql, e);
        }
    }
    
    /**
     * Append the WHERE clause, checking each field and operator and coercing each value
     * to its column's type.
     */
    private void appendWhere(StringBuilder sql, List<Object> params, TableSchema schema, QuerySpecification spec) {
        String separator = " WHERE ";
        for (QuerySpecification.Filter filter : spec.getFilters()) {
            ColumnSchema column = schema.getColumn(filter.field()); // throws if the table has no such column
            String operator = checkedOperator(filter.operator());
            sql.append(separator).append(names.column(schema, filter.field())).append(" ");
            separator = " AND ";
            if (filter.value() == null && operator.equals("=")) {
                sql.append("IS NULL");
            } else if (filter.value() == null && (operator.equals("<>") || operator.equals("!="))) {
                sql.append("IS NOT NULL");
            } else {
                sql.append(operator).append(" ?");
                params.add(coercionService.coerce(filter.value(), column));
            }
        }
    }
    
    private static String checkedOperator(String operator) {
        String normalized = operator == null
                ? ""
                : operator.trim().replaceAll("\\s+", " ").toUpperCase(Locale.ROOT);
        if (!ALLOWED_OPERATORS.contains(normalized)) {
            throw new IllegalArgumentException("Unsupported filter operator: " + operator);
        }
        return normalized;
    }
}
