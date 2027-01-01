package io.mdse.spring.boot;

import io.mdse.dynamic.dependency.RecordDependencyChecker;
import io.mdse.dynamic.query.DynamicQueryExecutor;
import io.mdse.dynamic.repository.DynamicRepository;
import io.mdse.metadata.introspection.IntrospectionConfig;
import io.mdse.metadata.introspection.JdbcSchemaIntrospector;
import io.mdse.metadata.introspection.SchemaIntrospector;
import io.mdse.metadata.introspection.SchemaRegistryLoader;
import io.mdse.metadata.registry.SchemaRegistry;
import io.mdse.metadata.service.CoercionService;
import io.mdse.metadata.service.FormatterService;
import io.mdse.metadata.service.ValidationService;
import io.mdse.metadata.service.impl.StandardCoercionService;
import io.mdse.metadata.service.impl.StandardFormatterService;
import io.mdse.metadata.service.impl.StandardValidationService;

import jakarta.persistence.EntityManagerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnSingleCandidate;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.datasource.TransactionAwareDataSourceProxy;

import javax.sql.DataSource;

/**
 * Sets up MDSE for the application's database. Every bean steps aside when the application defines its own.
 *
 * MDSE can reach every table and column, including password hashes. Never pass a table name
 * from a web request straight to it.
 */
@AutoConfiguration(after = DataSourceAutoConfiguration.class)
@ConditionalOnSingleCandidate(DataSource.class)
public class MdseAutoConfiguration {
    
    @Bean
    @ConditionalOnMissingBean
    SchemaIntrospector mdseSchemaIntrospector(DataSource dataSource, ObjectProvider<IntrospectionConfig> config) {
        return new JdbcSchemaIntrospector(dataSource, config.getIfAvailable(() -> IntrospectionConfig.DEFAULT));
    }
    
    /**
     * Filled only once the tables exist. The annotation waits for Flyway, Liquibase and SQL scripts.
     * JPA isn't covered by it, so asking for the entity manager factories makes them create their tables first.
     */
    @Bean
    @ConditionalOnMissingBean
    @DependsOnDatabaseInitialization
    SchemaRegistry mdseSchemaRegistry(SchemaIntrospector introspector, ObjectProvider<EntityManagerFactory> jpa) {
        // With background bootstrapping, the call on the factory waits until it is done.
        jpa.stream().forEach(EntityManagerFactory::isOpen);
        SchemaRegistry registry = new SchemaRegistry();
        new SchemaRegistryLoader(introspector, registry).load();
        return registry;
    }
    
    /** For reading the tables again after the database structure changes. */
    @Bean
    @ConditionalOnMissingBean
    SchemaRegistryLoader mdseSchemaRegistryLoader(SchemaIntrospector introspector, SchemaRegistry registry) {
        return new SchemaRegistryLoader(introspector, registry);
    }
    
    @Bean
    @ConditionalOnMissingBean
    CoercionService mdseCoercionService() {
        return new StandardCoercionService();
    }
    
    @Bean
    @ConditionalOnMissingBean
    ValidationService mdseValidationService() {
        return new StandardValidationService();
    }
    
    @Bean
    @ConditionalOnMissingBean
    FormatterService mdseFormatterService() {
        return new StandardFormatterService();
    }
    
    @Bean
    @ConditionalOnMissingBean
    DynamicRepository mdseDynamicRepository(DataSource dataSource, SchemaRegistry registry, CoercionService coercion,
                                            ValidationService validation, FormatterService formatter) {
        return new DynamicRepository(transactionAware(dataSource), registry, coercion, validation, formatter);
    }
    
    @Bean
    @ConditionalOnMissingBean
    DynamicQueryExecutor mdseDynamicQueryExecutor(DataSource dataSource, SchemaRegistry registry,
                                                  DynamicRepository repository, CoercionService coercion) {
        return new DynamicQueryExecutor(transactionAware(dataSource), registry, repository, coercion);
    }
    
    @Bean
    @ConditionalOnMissingBean
    RecordDependencyChecker mdseRecordDependencyChecker(SchemaRegistry registry, DynamicRepository repository) {
        return new RecordDependencyChecker(registry, repository);
    }
    
    /**
     * Makes MDSE use the connection of the current Spring transaction, so that its writes
     * commit and roll back together with everything else in it.
     */
    private static DataSource transactionAware(DataSource dataSource) {
        return new TransactionAwareDataSourceProxy(dataSource);
    }
}
