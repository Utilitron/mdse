package io.mdse.generation.bootstrap;

import io.mdse.metadata.introspection.JdbcSchemaIntrospector;
import io.mdse.metadata.introspection.SchemaRegistryLoader;
import io.mdse.metadata.registry.SchemaRegistry;

import jakarta.persistence.IdClass;
import org.h2.jdbcx.JdbcDataSource;
import org.hibernate.SessionFactory;
import org.hibernate.boot.registry.BootstrapServiceRegistryBuilder;
import org.hibernate.cfg.Configuration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.Serializable;
import java.sql.Connection;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Generated entities compile for tables found in real databases")
class GeneratedCodeTest {
    
    private GenerationOrchestrator orchestrator;
    private JdbcDataSource dataSource;
    
    @BeforeEach
    void setUp() throws Exception {
        dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE");
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TABLE companies (id UUID PRIMARY KEY, founded DATE, opens TIME, logo BLOB, tags VARCHAR ARRAY,
                        "class" INTEGER, "2nd name" VARCHAR(20), first_name VARCHAR(20));
                    CREATE TABLE addresses (id BIGINT PRIMARY KEY, billing_id UUID REFERENCES companies, company_id UUID REFERENCES companies,
                        "company" VARCHAR(10), parent_id BIGINT REFERENCES addresses);
                    CREATE TABLE visits (visit_day DATE, address_id BIGINT REFERENCES addresses, PRIMARY KEY (visit_day, address_id));
                    CREATE TABLE visit_notes (id BIGINT PRIMARY KEY, visit_day DATE, address_id BIGINT,
                        FOREIGN KEY (visit_day, address_id) REFERENCES visits)""");
        }
        SchemaRegistry registry = new SchemaRegistry();
        JdbcSchemaIntrospector introspector = new JdbcSchemaIntrospector(dataSource);
        new SchemaRegistryLoader(introspector, registry).load();
        orchestrator = new GenerationOrchestrator(introspector, registry);
    }
    
    @Test
    void everyTableCompiles() throws Exception {
        GenerationSession session = orchestrator.generateAll(GenerationConfig.jpa("test.entities"));
        
        assertThat(session.getSources()).containsOnlyKeys("test.entities.Company", "test.entities.Address",
                "test.entities.Visit", "test.entities.VisitNote");
        Class<?> company = session.loadClass("test.entities.Company");
        assertThat(company.getDeclaredField("id").getType()).isEqualTo(UUID.class);
        assertThat(company.getDeclaredField("founded").getType()).isEqualTo(java.sql.Date.class);
        assertThat(company.getDeclaredField("logo").getType()).isEqualTo(byte[].class);
        assertThat(company.getDeclaredField("firstName")).isNotNull();
    }
    
    @Test
    void hibernateAcceptsTheEntitiesForTheTables() throws Exception {
        GenerationSession session = orchestrator.generateAll(GenerationConfig.jpa("test.entities"));
        ClassLoader loader = session.loadClass("test.entities.Visit").getClassLoader();
        Configuration hibernate = new Configuration(new BootstrapServiceRegistryBuilder().applyClassLoader(loader).build())
                .setProperty("hibernate.connection.url", dataSource.getURL())
                .setProperty("hibernate.hbm2ddl.auto", "none");
        for (String name : session.getSources().keySet()) {
            hibernate.addAnnotatedClass(session.loadClass(name));
        }
        
        try (SessionFactory sessions = hibernate.buildSessionFactory()) {
            for (String name : List.of("Company", "Address", "Visit", "VisitNote")) {
                sessions.inSession(s -> assertThat(s.createSelectionQuery("from " + name, Object.class).list()).isEmpty());
            }
        }
    }
    
    @Test
    void twoForeignKeysToOneTableGetTheirOwnFields() throws Exception {
        String source = orchestrator.generateAll(GenerationConfig.jpa("test.entities")).getSources().get("test.entities.Address");
        
        assertThat(source).contains("private Company billing;", "private String company;", "private Company companyRef;");
    }
    
    @Test
    void compositeKeysGetAKeyClass() throws Exception {
        Class<?> visit = orchestrator.generateAll(GenerationConfig.jpa("test.entities")).loadClass("test.entities.Visit");
        
        Class<?> key = visit.getAnnotation(IdClass.class).value();
        assertThat(Serializable.class).isAssignableFrom(key);
        assertThat(key.getDeclaredConstructor().newInstance()).isEqualTo(key.getDeclaredConstructor().newInstance());
    }
    
    @Test
    void foreignKeysOfSeveralColumnsJoinOnAllOfThem() throws Exception {
        String source = orchestrator.generateAll(GenerationConfig.jpa("test.entities")).getSources().get("test.entities.VisitNote");
        
        assertThat(source).contains("name = \"visit_day\", referencedColumnName = \"visit_day\"",
                "name = \"address_id\", referencedColumnName = \"address_id\"");
    }
    
    @Test
    void tablesOutsideTheSelectionAreNotReferenced() throws Exception {
        GenerationSession session = orchestrator.generateTables(GenerationConfig.jpa("test.entities"), List.of("addresses"));
        
        assertThat(session.getSources().get("test.entities.Address")).contains("billingId").doesNotContain("private Company");
    }
}
