package io.mdse.ui;

import io.mdse.generation.compiler.JdkCompiler;
import io.mdse.generation.loader.SessionClassLoader;
import org.hibernate.boot.registry.BootstrapServiceRegistryBuilder;
import org.hibernate.cfg.Configuration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:designs;DB_CLOSE_DELAY=-1",
        "mdse.ui.import.url=" + MdseUiTest.SHOP,
        "mdse.ui.import.username=sa",
        "mdse.ui.import.password="
})
@AutoConfigureMockMvc
class MdseUiTest {
    
    static final String SHOP = "jdbc:h2:mem:shop;DB_CLOSE_DELAY=-1";
    
    @Autowired
    MockMvc mvc;
    @Autowired
    TableDesignRepository designs;
    
    @BeforeEach
    void startEmpty() {
        designs.deleteAll();
    }
    
    @Test
    void designsATableAndGeneratesCodeThatWorks() throws Exception {
        send(post("/schemas/default/tables").param("tableName", "order_items").param("schemaName", ""))
                .andExpect(redirectedUrl("/schemas/default/tables/order_items"));
        String table = "/schemas/default/tables/order_items";
        send(post(table + "/templates").param("templateName", "id_bigint")).andExpect(redirectedUrl(table));
        send(post(table + "/templates").param("templateName", "full_audit_trail"))
                .andExpect(flash().attribute("success", "Added 4 columns"));
        send(post(table + "/templates").param("templateName", "timestamp_audit"))
                .andExpect(flash().attribute("success", "The table already has these columns"));
        for (SqlType type : SqlType.values()) {
            send(post(table + "/columns").param("columnName", "a_" + type.name().toLowerCase())
                    .param("sqlType", type.name()).param("nullable", "on"))
                    .andExpect(status().isOk()).andExpect(content().string(containsString("a_" + type.name().toLowerCase())))
                    .andExpect(content().string(not(containsString("role=\"alert\""))))
                    .andExpect(content().string(not(containsString("<html"))));
        }
        send(get(table)).andExpect(status().isOk()).andExpect(content().string(containsString("Primary, automatic")));
        
        var schema = designs.findAll().get(0).getSchema();
        assertThat(schema.getPrimaryKey().getColumnNames()).containsExactly("id");
        assertThat(schema.getColumns()).hasSize(5 + SqlType.values().length);
        
        Map<String, String> sources = unzip(send(post("/schemas/default/code").param("packageName", "com.example.model")
                .param("tableNames", "order_items")).andExpect(status().isOk()));
        assertThat(sources).containsOnlyKeys("com/example/model/OrderItem.java");
        useInHibernate(sources);
    }
    
    @Test
    void aColumnIsRequiredUnlessTheBoxIsTicked() throws Exception {
        createTable("t");
        send(post("/schemas/default/tables/t/columns").param("columnName", "a").param("sqlType", "TEXT"));
        send(post("/schemas/default/tables/t/columns").param("columnName", "b").param("sqlType", "TEXT").param("nullable", "on"));
        var schema = designs.findAll().get(0).getSchema();
        assertThat(schema.getColumn("a").isNullable()).isFalse();
        assertThat(schema.getColumn("b").isNullable()).isTrue();
        
        send(post("/schemas/default/tables/t/columns/a/delete")).andExpect(redirectedUrl("/schemas/default/tables/t"));
        schema = designs.findAll().get(0).getSchema();
        assertThat(schema.getColumns()).hasSize(1);
        assertThat(schema.getColumn("b").getOrdinalPosition()).isEqualTo(1);
    }
    
    @Test
    void explainsWhatIsWrong() throws Exception {
        createTable("t");
        send(post("/schemas/default/tables").param("tableName", "T"))
                .andExpect(flash().attribute("problem", "There is already a table named T"));
        send(post("/schemas/default/tables").param("tableName", "x; drop table y")).andExpect(flash().attributeExists("problem"));
        send(post("/schemas/default/tables/t/columns").param("columnName", "<b>x").param("sqlType", "TEXT"))
                .andExpect(content().string(containsString("A name has only letters")));
        send(post("/schemas/default/tables/t/columns").param("columnName", "a").param("sqlType", "NOPE"))
                .andExpect(content().string(containsString("Choose a type")));
        send(post("/schemas/default/code").param("packageName", "com.example").param("tableNames", "t"))
                .andExpect(flash().attribute("problem", "t has no primary key, which an entity needs"));
        send(post("/schemas/default/code").param("packageName", "../x").param("tableNames", "t"))
                .andExpect(flash().attribute("problem", "A package name looks like com.example.model"));
        send(post("/schemas/default/code").param("packageName", "com.example"))
                .andExpect(flash().attribute("problem", "Choose at least one table"));
        send(get("/schemas/default/tables/nope")).andExpect(status().isNotFound())
                .andExpect(content().string(containsString("There is no table named nope")));
    }
    
    @Test
    void importsTablesWithoutChangingTheDatabase() throws Exception {
        JdbcTemplate shop = new JdbcTemplate(new DriverManagerDataSource(SHOP, "sa", ""));
        shop.execute("create table if not exists customers (id bigint generated always as identity primary key, name varchar(80) not null)");
        shop.execute("create table if not exists orders (id bigint primary key, customer_id bigint references customers(id), total decimal(10,2))");
        
        send(post("/schemas/default/import").param("tablePattern", "CUST%"))
                .andExpect(flash().attribute("success", "Imported 1 table"));
        send(post("/schemas/default/import"))
                .andExpect(flash().attribute("success", "Imported 1 table. Skipped 1 that were already here."));
        send(get("/schemas/default")).andExpect(content().string(containsString("CUSTOMERS")))
                .andExpect(content().string(containsString("<code>jdbc:h2:mem:shop</code>")));
        assertThat(shop.queryForObject("select count(*) from information_schema.tables where table_schema = 'PUBLIC'", Integer.class)).isEqualTo(2);
        
        send(post("/schemas/default/code").param("packageName", "com.example").param("tableNames", "ORDERS"))
                .andExpect(flash().attribute("problem", "ORDERS refers to CUSTOMERS, so choose that table too"));
        useInHibernate(unzip(send(post("/schemas/default/code").param("packageName", "com.example")
                .param("tableNames", "ORDERS", "CUSTOMERS")).andExpect(status().isOk())));
        
        // The foreign key goes with its column, and the design still loads
        send(post("/schemas/default/tables/ORDERS/columns/CUSTOMER_ID/delete"));
        assertThat(designs.findById("default:ORDERS").orElseThrow().getSchema().getForeignKeys()).isEmpty();
    }
    
    @Test
    void otherWebsitesCannotUseIt() throws Exception {
        mvc.perform(get("/schemas/default").header("Host", "evil.example")).andExpect(status().isForbidden());
        mvc.perform(get("/schemas/default").header("Host", "localhost.evil.example:8090")).andExpect(status().isForbidden());
        for (String origin : new String[]{"https://evil.example", "null", "http://localhost:3000"}) {
            mvc.perform(post("/schemas/default/tables").param("tableName", "x").header("Host", "localhost:8090")
                    .header("Origin", origin)).andExpect(status().isForbidden());
        }
        mvc.perform(post("/schemas/default/tables").param("tableName", "x").header("Host", "localhost:8090")
                .header("Sec-Fetch-Site", "cross-site")).andExpect(status().isForbidden());
        assertThat(designs.count()).isZero();
        mvc.perform(post("/schemas/default/tables").param("tableName", "x").header("Host", "localhost:8090")
                .header("Origin", "http://localhost:8090")).andExpect(status().is3xxRedirection());
        assertThat(designs.count()).isEqualTo(1);
    }
    
    private void createTable(String name) throws Exception {
        send(post("/schemas/default/tables").param("tableName", name)).andExpect(status().is3xxRedirection());
    }
    
    private ResultActions send(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header("Host", "localhost:8090"));
    }
    
    private static Map<String, String> unzip(ResultActions result) throws Exception {
        Map<String, String> files = new TreeMap<>();
        try (var zip = new ZipInputStream(new ByteArrayInputStream(result.andReturn().getResponse().getContentAsByteArray()))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                files.put(entry.getName(), new String(zip.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return files;
    }
    
    private static void useInHibernate(Map<String, String> files) throws Exception {
        Map<String, String> sources = new TreeMap<>();
        files.forEach((path, source) -> sources.put(path.replace(".java", "").replace('/', '.'), source));
        ClassLoader own = MdseUiTest.class.getClassLoader();
        ClassLoader generated = new SessionClassLoader("test", new JdkCompiler().compile(sources, own).getClassBytesMap(), own);
        var hibernate = new Configuration(new BootstrapServiceRegistryBuilder().applyClassLoader(generated).build())
                .setProperty("hibernate.connection.url", "jdbc:h2:mem:generated")
                .setProperty("hibernate.boot.allow_jdbc_metadata_access", "false")
                .setProperty("hibernate.dialect", "org.hibernate.dialect.H2Dialect");
        for (String name : sources.keySet()) {
            hibernate.addAnnotatedClass(generated.loadClass(name));
        }
        try (var sessions = hibernate.buildSessionFactory()) {
            assertThat(sessions.getMetamodel().getEntities()).hasSize(sources.size());
        }
    }
}
