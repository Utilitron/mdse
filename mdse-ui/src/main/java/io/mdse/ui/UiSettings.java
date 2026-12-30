package io.mdse.ui;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.boot.context.properties.bind.Name;

import java.util.Set;

/**
 * @param allowedHosts the names in the address bar that mdse-ui answers to
 * @param importFrom the database that tables are imported from
 */
@ConfigurationProperties("mdse.ui")
public record UiSettings(@DefaultValue({"localhost", "127.0.0.1", "[::1]"}) Set<String> allowedHosts,
                         @Name("import") @DefaultValue Database importFrom) {
    
    public record Database(String url, String username, String password) {
        
        public boolean isSet() {
            return url != null && !url.isBlank();
        }
        
        /** Without the part that can hold a password. */
        public String displayName() {
            return isSet() ? url.replaceAll("[?;].*", "").replaceAll("//[^/@]*@", "//") : "";
        }
    }
}
