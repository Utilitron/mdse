package io.mdse.spring.boot;

import io.mdse.dynamic.dependency.RecordDependencyChecker;
import io.mdse.dynamic.query.DynamicQueryExecutor;
import io.mdse.dynamic.repository.DynamicRepository;
import io.mdse.metadata.introspection.IntrospectionConfig;
import io.mdse.metadata.introspection.SchemaRegistryLoader;
import io.mdse.metadata.registry.SchemaRegistry;
import io.mdse.metadata.service.ValidationService;
import io.mdse.metadata.service.impl.StandardValidationService;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceInitializationAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceTransactionManagerAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.JdbcTemplateAutoConfiguration;
import org.springframework.boot.jpa.autoconfigure.EntityManagerFactoryBuilderCustomizer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.transaction.autoconfigure.TransactionAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class MdseAutoConfigurationTest {
    
    private final ApplicationContextRunner withoutDatabase = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(MdseAutoConfiguration.class));
    
    private final ApplicationContextRunner withDatabase = withoutDatabase
            .withConfiguration(AutoConfigurations.of(DataSourceAutoConfiguration.class,
                    DataSourceInitializationAutoConfiguration.class, DataSourceTransactionManagerAutoConfiguration.class,
                    JdbcTemplateAutoConfiguration.class, TransactionAutoConfiguration.class))
            .withPropertyValues("spring.datasource.url=jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
    
    private final ApplicationContextRunner withScript = withDatabase
            .withPropertyValues("spring.sql.init.schema-locations=classpath:test-schema.sql");
    
    @Test
    void tablesFromJpaAreLoaded() {
        withDatabase.withConfiguration(AutoConfigurations.of(HibernateJpaAutoConfiguration.class))
                .withUserConfiguration(JpaApplication.class)
                .withPropertyValues("spring.jpa.hibernate.ddl-auto=update")
                .run(context -> assertThat(context.getBean(SchemaRegistry.class).get("note")).isPresent());
    }
    
    @Test
    void tablesFromJpaStartingInTheBackgroundAreLoaded() {
        withDatabase.withConfiguration(AutoConfigurations.of(HibernateJpaAutoConfiguration.class))
                .withUserConfiguration(JpaApplication.class, BackgroundJpa.class)
                .withPropertyValues("spring.jpa.hibernate.ddl-auto=update")
                .run(context -> assertThat(context.getBean(SchemaRegistry.class).get("note")).isPresent());
    }
    
    @Test
    void tablesFromFlywayAreLoaded() {
        withDatabase.withConfiguration(AutoConfigurations.of(FlywayAutoConfiguration.class))
                .run(context -> assertThat(context.getBean(SchemaRegistry.class).get("from_flyway")).isPresent());
    }
    
    @Test
    void tablesFromScriptsAreLoadedWithoutJpa() {
        withScript.run(context -> {
            assertThat(context.getBean(SchemaRegistry.class).get("from_script")).isPresent();
            assertThat(context).hasSingleBean(DynamicQueryExecutor.class);
            assertThat(context).hasSingleBean(RecordDependencyChecker.class);
        });
    }
    
    @Test
    void writesRollBackWithTheSpringTransaction() {
        withScript.run(context -> {
            DynamicRepository repository = context.getBean(DynamicRepository.class);
            context.getBean(TransactionTemplate.class).executeWithoutResult(status -> {
                repository.insert("from_script", Map.of("ID", 1L));
                assertThat(repository.count("from_script")).isEqualTo(1);
                status.setRollbackOnly();
            });
            
            assertThat(repository.count("from_script")).isZero();
        });
    }
    
    @Test
    void newTablesAreFoundByLoadingAgain() {
        withScript.run(context -> {
            context.getBean(JdbcTemplate.class).execute("CREATE TABLE later (id BIGINT PRIMARY KEY)");
            SchemaRegistry registry = context.getBean(SchemaRegistry.class);
            assertThat(registry.get("later")).isEmpty();
            
            context.getBean(SchemaRegistryLoader.class).load();
            
            assertThat(registry.get("later")).isPresent();
        });
    }
    
    @Test
    void theApplicationsOwnBeansAreUsed() {
        withScript.withUserConfiguration(OwnParts.class).run(context -> {
            assertThat(context).getBean(ValidationService.class).isSameAs(OwnParts.VALIDATION);
            assertThat(context.getBean(SchemaRegistry.class).getAll()).isEmpty();
        });
    }
    
    @Test
    void nothingIsSetUpWithoutOneClearDatabase() {
        withoutDatabase.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(SchemaRegistry.class));
        withoutDatabase.withUserConfiguration(TwoDatabases.class)
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(SchemaRegistry.class));
    }
    
    @Configuration
    @AutoConfigurationPackage
    static class JpaApplication {
    }
    
    @Configuration
    static class BackgroundJpa {
        
        @Bean
        EntityManagerFactoryBuilderCustomizer startInBackground() {
            return builder -> builder.setBootstrapExecutor(new SimpleAsyncTaskExecutor());
        }
    }
    
    @Configuration
    static class OwnParts {
        
        static final ValidationService VALIDATION = new StandardValidationService();
        
        @Bean
        ValidationService ownValidation() {
            return VALIDATION;
        }
        
        @Bean
        IntrospectionConfig noTables() {
            return IntrospectionConfig.builder().tableNamePattern("NOTHING").build();
        }
    }
    
    @Configuration
    static class TwoDatabases {
        
        @Bean
        DataSource first() {
            return new DriverManagerDataSource("jdbc:h2:mem:first");
        }
        
        @Bean
        DataSource second() {
            return new DriverManagerDataSource("jdbc:h2:mem:second");
        }
    }
}
