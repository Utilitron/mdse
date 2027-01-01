package io.mdse.dynamic;

import io.mdse.dynamic.dependency.RecordDependencyChecker;
import io.mdse.dynamic.dependency.RecordReference;
import io.mdse.dynamic.exception.RecordNotFoundException;
import io.mdse.dynamic.model.DynamicRecord;
import io.mdse.dynamic.query.DynamicQueryExecutor;
import io.mdse.dynamic.query.QuerySpecification;
import io.mdse.dynamic.repository.DynamicRepository;
import io.mdse.metadata.exception.ValidationException;
import io.mdse.metadata.introspection.JdbcSchemaIntrospector;
import io.mdse.metadata.introspection.SchemaRegistryLoader;
import io.mdse.metadata.registry.SchemaRegistry;
import io.mdse.metadata.schema.SortDirection;
import io.mdse.metadata.service.impl.StandardCoercionService;
import io.mdse.metadata.service.impl.StandardFormatterService;
import io.mdse.metadata.service.impl.StandardValidationService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.zapodot.junit.db.annotations.EmbeddedDatabase;
import org.zapodot.junit.db.annotations.EmbeddedDatabaseTest;
import org.zapodot.junit.db.common.Engine;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@EmbeddedDatabaseTest(engine = Engine.H2, initialSqlResources = "classpath:test-schema.sql")
@DisplayName("Dynamic access against a real database")
class DynamicAccessIntegrationTest {
    
    private DataSource dataSource;
    private SchemaRegistry registry;
    private SchemaRegistryLoader loader;
    private DynamicRepository repository;
    private DynamicQueryExecutor executor;
    private RecordDependencyChecker checker;
    
    @BeforeEach
    void setUp(final @EmbeddedDatabase DataSource dataSource) {
        this.dataSource = dataSource;
        registry = new SchemaRegistry();
        loader = new SchemaRegistryLoader(new JdbcSchemaIntrospector(dataSource), registry);
        loader.load();
        repository = new DynamicRepository(dataSource, registry, new StandardCoercionService(),
                new StandardValidationService(), new StandardFormatterService());
        executor = new DynamicQueryExecutor(dataSource, registry, repository);
        checker = new RecordDependencyChecker(registry, repository);
    }
    
    @Test
    void loaderRegistersEveryTable() {
        assertThat(loader.load()).isEqualTo(5);
        assertThat(registry.getAll()).hasSize(5);
        assertThat(registry.get("customers")).isPresent();
    }
    
    // --- queries ---
    
    @Test
    void searchFiltersAndSorts() {
        QuerySpecification spec = new QuerySpecification();
        spec.getFilters().add(new QuerySpecification.Filter("name", " like ", "Widget%"));
        spec.getFilters().add(new QuerySpecification.Filter("price", ">", "20"));
        spec.getSorts().add(new QuerySpecification.Sort("price", SortDirection.DESC));
        
        assertThat(executor.search("products", spec))
                .extracting(record -> record.getValue("SKU"))
                .containsExactly("PROD-003", "PROD-002");
        assertThat(executor.count("products", spec)).isEqualTo(2);
    }
    
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "= 1 OR 1 =", "IS NOT NULL OR id =", "; DROP TABLE customers; --"})
    void rejectsUnknownOperators(String operator) {
        QuerySpecification spec = new QuerySpecification();
        spec.getFilters().add(new QuerySpecification.Filter("id", operator, 1));
        
        assertThatThrownBy(() -> executor.search("customers", spec)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> executor.count("customers", spec)).isInstanceOf(IllegalArgumentException.class);
    }
    
    @Test
    void rejectsUnknownFields() {
        QuerySpecification filter = new QuerySpecification();
        filter.getFilters().add(new QuerySpecification.Filter("1 = 1 OR id", "=", 1));
        QuerySpecification sort = new QuerySpecification();
        sort.getSorts().add(new QuerySpecification.Sort("(SELECT 1)", SortDirection.ASC));
        
        assertThatThrownBy(() -> executor.search("customers", filter)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> executor.search("customers", sort)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> repository.count("customers", Map.of("1 = 1 OR id", 1)))
                .isInstanceOf(IllegalArgumentException.class);
    }
    
    // --- partial updates ---
    
    @Test
    void updateModifiedLeavesOtherColumnsAlone() {
        DynamicRecord mine = repository.findById("customers", 1L).orElseThrow();
        DynamicRecord theirs = repository.findById("customers", 1L).orElseThrow();
        theirs.setValue("EMAIL", "new@example.com");
        repository.updateModified("customers", 1L, theirs);
        
        mine.setValue("NAME", "Johnny");
        repository.updateModified("customers", 1L, mine);
        
        DynamicRecord saved = repository.findById("customers", 1L).orElseThrow();
        assertThat(saved.getValue("NAME")).isEqualTo("Johnny");
        assertThat(saved.getValue("EMAIL")).isEqualTo("new@example.com");
        assertThat(mine.isModified()).isFalse();
    }
    
    @Test
    void updateModifiedAcceptsPartialRecordButStillValidatesIt() {
        DynamicRecord partial = new DynamicRecord();
        partial.setValue("NAME", "Only a name");
        repository.updateModified("customers", 1L, partial);
        assertThat(repository.findById("customers", 1L).orElseThrow().getValue("NAME")).isEqualTo("Only a name");
        
        DynamicRecord invalid = repository.findById("customers", 1L).orElseThrow();
        invalid.setValue("NAME", null);
        assertThatThrownBy(() -> repository.updateModified("customers", 1L, invalid))
                .isInstanceOf(ValidationException.class);
    }
    
    // --- delete checks ---
    
    @Test
    void reportsRowsThatBlockADelete() {
        List<RecordReference> blocking = checker.findBlockingReferences("products", 1L);
        
        assertThat(blocking).singleElement().satisfies(reference -> {
            assertThat(reference.foreignKey().getSourceTable()).isEqualTo("ORDER_ITEMS");
            assertThat(reference.rowCount()).isEqualTo(2);
        });
    }
    
    @Test
    void cascadingRowsAreReportedButDoNotBlock() {
        assertThat(checker.findReferences("orders", 1L)).hasSize(1);
        assertThat(checker.findBlockingReferences("orders", 1L)).isEmpty();
    }
    
    @Test
    void unreferencedRecordHasNoReferences() {
        assertThat(checker.findReferences("products", 3L)).isEmpty();
    }
    
    @Test
    void missingRecordIsAnError() {
        assertThatThrownBy(() -> checker.findReferences("products", 999L))
                .isInstanceOf(RecordNotFoundException.class);
    }
    
    @Test
    void rowPointingAtItselfDoesNotBlock() throws SQLException {
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE IF NOT EXISTS employees (id BIGINT PRIMARY KEY, manager_id BIGINT REFERENCES employees(id))");
            statement.execute("INSERT INTO employees VALUES (1, 1), (2, 1), (3, 3)");
        }
        loader.load();
        
        assertThat(checker.findBlockingReferences("employees", 3L)).isEmpty();
        assertThat(checker.findBlockingReferences("employees", 1L)).singleElement()
                .extracting(RecordReference::rowCount).isEqualTo(1L);
    }
    
    @Test
    void namesThatNeedQuotesWork() throws SQLException {
        JdbcDataSource source = new JdbcDataSource();
        source.setURL("jdbc:h2:mem:my-app;DB_CLOSE_DELAY=-1");
        try (Connection connection = source.getConnection(); Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE \"line-items\" (\"item id\" BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY, "
                    + "\"the \"\"name\"\"\" VARCHAR(50), price INT)");
        }
        SchemaRegistry tables = new SchemaRegistry();
        new SchemaRegistryLoader(new JdbcSchemaIntrospector(source), tables).load();
        DynamicRepository items = new DynamicRepository(source, tables, new StandardCoercionService(),
                new StandardValidationService(), new StandardFormatterService());
        String name = "the \"name\"";
        
        items.insert("line-items", Map.of(name, "Pen", "PRICE", 2));
        items.insert("line-items", Map.of(name, "Ink", "PRICE", 5));
        assertThat(items.findById("line-items", 1L)).get().extracting(item -> item.getValue(name)).isEqualTo("Pen");
        assertThat(items.findByColumn("line-items", name, "Ink")).hasSize(1);
        assertThat(items.count("line-items", Map.of(name, "Ink"))).isEqualTo(1);
        
        DynamicRecord pen = items.findById("line-items", 1L).orElseThrow();
        pen.setValue(name, "Pencil");
        items.updateModified("line-items", 1L, pen);
        QuerySpecification query = new QuerySpecification();
        query.getFilters().add(new QuerySpecification.Filter("THE \"NAME\"", "LIKE", "%c%"));
        query.getSorts().add(new QuerySpecification.Sort("item id", SortDirection.DESC));
        assertThat(new DynamicQueryExecutor(source, tables, items).search("line-items", query)).singleElement()
                .extracting(item -> item.getValue(name)).isEqualTo("Pencil");
        
        items.delete("line-items", 1L);
        assertThat(items.deleteByColumns("line-items", Map.of(name, "Ink"))).isEqualTo(1);
        assertThat(items.count("line-items")).isZero();
    }
}
