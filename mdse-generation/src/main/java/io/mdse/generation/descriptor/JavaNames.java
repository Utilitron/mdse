package io.mdse.generation.descriptor;

import javax.lang.model.SourceVersion;

/** Turns table and column names into names that Java accepts. */
final class JavaNames {
    
    private JavaNames() {
    }
    
    /** "order_items" and "ORDER_ITEMS" become "orderItems". A name in camel case stays as it is. */
    static String field(String name) {
        String result = camelCase(name, false);
        return SourceVersion.isKeyword(result) ? result + "_" : result;
    }
    
    /** "order_items" becomes "OrderItem". */
    static String type(String tableName) {
        return camelCase(singular(tableName), true);
    }
    
    private static String camelCase(String name, boolean upperStart) {
        // All upper case is how some databases write every name, so it says nothing about words
        boolean keepCase = !name.equals(name.toUpperCase());
        StringBuilder result = new StringBuilder();
        boolean wordStart = false;
        for (char c : name.toCharArray()) {
            if (c == '_' || !Character.isJavaIdentifierPart(c)) {
                wordStart = !result.isEmpty();
            } else if (result.isEmpty()) {
                result.append(upperStart ? Character.toUpperCase(c) : Character.toLowerCase(c));
            } else {
                result.append(wordStart ? Character.toUpperCase(c) : keepCase ? c : Character.toLowerCase(c));
                wordStart = false;
            }
        }
        if (result.isEmpty() || !Character.isJavaIdentifierStart(result.charAt(0))) {
            result.insert(0, '_');
        }
        return result.toString();
    }
    
    /** A guess that fits most English table names. */
    private static String singular(String name) {
        String lower = name.toLowerCase();
        if (lower.endsWith("ies") && lower.length() > 4) {
            return name.substring(0, name.length() - 3) + (name.endsWith("S") ? "Y" : "y");
        }
        if (lower.matches(".*(ss|sh|x|zz)es")) {
            return name.substring(0, name.length() - 2);
        }
        return lower.matches(".+[^sui]s") ? name.substring(0, name.length() - 1) : name;
    }
}
