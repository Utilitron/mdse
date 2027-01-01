package io.mdse.dynamic;

import io.mdse.dynamic.model.DynamicRecord;
import io.mdse.dynamic.query.DynamicQueryExecutor;
import io.mdse.dynamic.query.QuerySpecification;
import io.mdse.dynamic.repository.DynamicRepository;
import io.mdse.metadata.exception.CoercionException;
import io.mdse.metadata.introspection.IntrospectionConfig;
import io.mdse.metadata.introspection.JdbcSchemaIntrospector;
import io.mdse.metadata.introspection.SchemaRegistryLoader;
import io.mdse.metadata.registry.SchemaRegistry;
import io.mdse.metadata.schema.ColumnSchema;
import io.mdse.metadata.schema.SortDirection;
import io.mdse.metadata.schema.TableSchema;
import io.mdse.metadata.service.impl.StandardCoercionService;
import io.mdse.metadata.service.impl.StandardFormatterService;
import io.mdse.metadata.service.impl.StandardValidationService;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.postgresql.ds.PGSimpleDataSource;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Runs on H2, and on PostgreSQL too if MDSE_TEST_POSTGRES_URL is set. Its tables are dropped and created again. */
@DisplayName("Column types and keys on real databases")
class ColumnTypesTest {
    
    private record Database(String name, DataSource dataSource, String text, String binary) {
        @Override
        public String toString() {
            return name;
        }
    }
    
    static List<Database> databases() {
        List<Database> databases = new ArrayList<>();
        JdbcDataSource h2 = new JdbcDataSource();
        h2.setURL("jdbc:h2:mem:types;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE");
        databases.add(new Database("H2", h2, "CLOB", "BLOB"));
        String url = System.getenv("MDSE_TEST_POSTGRES_URL");
        if (url != null) {
            PGSimpleDataSource postgres = new PGSimpleDataSource();
            postgres.setURL(url);
            databases.add(new Database("PostgreSQL", postgres, "TEXT", "BYTEA"));
        }
        return databases;
    }
    
    private SchemaRegistry registry;
    private DynamicRepository repository;
    private DynamicQueryExecutor executor;
    
    private void load(Database database, String... statements) throws SQLException {
        try (Connection connection = database.dataSource().getConnection(); Statement statement = connection.createStatement()) {
            statement.execute("DROP TABLE IF EXISTS type_samples, late_keys, user_role, userxrole, notes");
            for (String sql : statements) {
                statement.execute(sql);
            }
        }
        registry = new SchemaRegistry();
        new SchemaRegistryLoader(new JdbcSchemaIntrospector(database.dataSource()), registry).load();
        repository = new DynamicRepository(database.dataSource(), registry, new StandardCoercionService(),
                new StandardValidationService(), new StandardFormatterService());
        executor = new DynamicQueryExecutor(database.dataSource(), registry, repository);
    }
    
    @ParameterizedTest
    @MethodSource("databases")
    void everyCommonTypeIsWrittenAndReadBack(Database database) throws SQLException {
        load(database, """
                CREATE TABLE type_samples (id UUID PRIMARY KEY, small SMALLINT, ratio REAL, opens TIME, body %s, data %s,
                big BIGINT, price NUMERIC(20, 2))""".formatted(database.text(), database.binary()));
        UUID id = UUID.randomUUID();
        repository.insert("type_samples", new HashMap<>(Map.of("id", id.toString(), "small", "7", "ratio", 1.5,
                "opens", "08:30:00", "body", "long text", "data", new byte[]{1, 2}, "big", 9007199254740993L,
                "price", 9007199254740993L)));
        
        DynamicRecord record = repository.findById("type_samples", id.toString()).orElseThrow();
        
        assertThat(record.getValue("id")).isEqualTo(id);
        assertThat(record.getValue("small")).isEqualTo((short) 7);
        assertThat(record.getValue("ratio")).isEqualTo(1.5f);
        assertThat(record.getValue("opens")).hasToString("08:30:00");
        assertThat(record.getValue("body")).isEqualTo("long text");
        assertThat(record.getValue("data")).isEqualTo(new byte[]{1, 2});
        assertThat(record.getValue("big")).isEqualTo(9007199254740993L);
        assertThat(record.getValue("price")).isEqualTo(new BigDecimal("9007199254740993.00"));
    }
    
    @ParameterizedTest
    @MethodSource("databases")
    void numbersThatDoNotFitAreRejected(Database database) throws SQLException {
        load(database, "CREATE TABLE notes (id INTEGER PRIMARY KEY)", "INSERT INTO notes VALUES (1)");
        
        // As an int this would be 1, and delete the wrong row
        assertThatThrownBy(() -> repository.delete("notes", 4294967297L)).isInstanceOf(CoercionException.class);
        assertThat(repository.count("notes")).isEqualTo(1);
    }
    
    @ParameterizedTest
    @MethodSource("databases")
    void insertReturnsTheKeyWhereverItsColumnIs(Database database) throws SQLException {
        load(database, """
                CREATE TABLE late_keys (code INTEGER DEFAULT 99, created TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
                id BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY)""");
        
        DynamicRecord record = repository.insert("late_keys", Map.of("code", 5));
        
        assertThat(record.getValue("id")).isEqualTo(1L);
    }
    
    @ParameterizedTest
    @MethodSource("databases")
    void computedColumnsAreNotWritten(Database database) throws SQLException {
        load(database, "CREATE TABLE notes (id INTEGER PRIMARY KEY, price INTEGER, "
                + "twice INTEGER GENERATED ALWAYS AS (price * 2)" + (database.name().equals("H2") ? ")" : " STORED)"));
        repository.insert("notes", Map.of("id", 1, "price", 4));
        
        DynamicRecord record = repository.findById("notes", 1).orElseThrow();
        record.setValue("price", 5);
        repository.update("notes", 1, record);
        
        assertThat(repository.findById("notes", 1).orElseThrow().getValue("twice")).isEqualTo(10);
    }
    
    @ParameterizedTest
    @MethodSource("databases")
    void tablesWithSimilarNamesStayApart(Database database) throws SQLException {
        // For JDBC an underscore in a name stands for any character
        load(database, "CREATE TABLE user_role (id INTEGER PRIMARY KEY, grade INTEGER)",
                "CREATE TABLE userxrole (id INTEGER PRIMARY KEY, other INTEGER)");
        
        assertThat(registry.getRequired("user_role").getColumns()).extracting(ColumnSchema::getColumnName)
                .containsExactly("id", "grade");
    }
    
    @ParameterizedTest
    @MethodSource("databases")
    void nullFindsRowsWithoutAValue(Database database) throws SQLException {
        load(database, "CREATE TABLE notes (id INTEGER PRIMARY KEY, parent INTEGER)",
                "INSERT INTO notes VALUES (1, NULL), (2, 1), (3, 1)");
        Map<String, Object> noParent = new HashMap<>();
        noParent.put("parent", null);
        
        assertThat(repository.findByColumn("notes", "parent", null)).hasSize(1);
        assertThat(repository.findByColumns("notes", noParent)).hasSize(1);
        assertThat(repository.count("notes", noParent)).isEqualTo(1);
        assertThat(executor.count("notes", filter("parent", "=", null))).isEqualTo(1);
        assertThat(executor.count("notes", filter("parent", "<>", null))).isEqualTo(2);
        assertThat(repository.deleteByColumns("notes", noParent)).isEqualTo(1);
    }
    
    @ParameterizedTest
    @MethodSource("databases")
    void pagesAreInKeyOrder(Database database) throws SQLException {
        load(database, "CREATE TABLE notes (id INTEGER PRIMARY KEY, parent INTEGER)",
                "INSERT INTO notes VALUES (3, 1), (1, 1), (2, 1)", "UPDATE notes SET parent = 2 WHERE id = 1");
        QuerySpecification spec = new QuerySpecification();
        spec.setPage(0);
        spec.setSize(2);
        
        assertThat(repository.findAll("notes", 0, 2)).extracting(r -> r.getValue("id")).containsExactly(1, 2);
        assertThat(executor.search("notes", spec)).extracting(r -> r.getValue("id")).containsExactly(1, 2);
        assertThat(repository.findAll("notes", Integer.MAX_VALUE, 2)).isEmpty();
        
        spec.getSorts().add(new QuerySpecification.Sort("parent", SortDirection.ASC));
        assertThat(executor.search("notes", spec)).extracting(r -> r.getValue("id")).containsExactly(2, 3);
        spec.getSorts().set(0, new QuerySpecification.Sort("ID", SortDirection.DESC));
        assertThat(executor.search("notes", spec)).extracting(r -> r.getValue("id")).containsExactly(3, 2);
    }
    
    @ParameterizedTest
    @MethodSource("databases")
    void introspectionOptionsLimitTheTables(Database database) throws SQLException {
        load(database, "CREATE TABLE notes (id INTEGER PRIMARY KEY)", "CREATE TABLE user_role (id INTEGER PRIMARY KEY)",
                "DROP VIEW IF EXISTS note_list", "CREATE VIEW note_list AS SELECT 1 AS one");
        
        assertThat(tables(database, IntrospectionConfig.builder().build())).contains("notes", "note_list");
        assertThat(tables(database, IntrospectionConfig.builder().includeViews(false).build()))
                .contains("notes").doesNotContain("note_list");
        assertThat(tables(database, IntrospectionConfig.builder().maxTables(1).build())).hasSize(1);
    }
    
    private static List<String> tables(Database database, IntrospectionConfig config) {
        return new JdbcSchemaIntrospector(database.dataSource(), config).introspectAll().stream()
                .map(TableSchema::getTableName).toList();
    }
    
    private static QuerySpecification filter(String field, String operator, Object value) {
        QuerySpecification spec = new QuerySpecification();
        spec.getFilters().add(new QuerySpecification.Filter(field, operator, value));
        return spec;
    }
}
