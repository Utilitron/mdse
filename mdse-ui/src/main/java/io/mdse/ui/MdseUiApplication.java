package io.mdse.ui;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

/**
 * Designs tables in the browser and generates code from them.
 */
@SpringBootApplication
@EnableConfigurationProperties(UiSettings.class)
public class MdseUiApplication {
    
    public static void main(String[] args) {
        SpringApplication.run(MdseUiApplication.class, args);
    }
}
