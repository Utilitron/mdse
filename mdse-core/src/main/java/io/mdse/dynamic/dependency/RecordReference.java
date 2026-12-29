package io.mdse.dynamic.dependency;

import io.mdse.metadata.schema.ForeignKeySchema;
import io.mdse.metadata.schema.ReferentialAction;

/**
 * Rows in another table (or the same one) that point at a record through one foreign key.
 *
 * @param foreignKey the foreign key the rows use
 * @param rowCount   how many rows point at the record, always more than zero
 */
public record RecordReference(ForeignKeySchema foreignKey, long rowCount) {
    
    /**
     * Whether these rows stop the record from being deleted.
     * An unknown delete rule counts as blocking, to be on the safe side.
     */
    public boolean isBlocking() {
        ReferentialAction rule = foreignKey.getDeleteRule();
        return rule != ReferentialAction.CASCADE
                && rule != ReferentialAction.SET_NULL
                && rule != ReferentialAction.SET_DEFAULT;
    }
}
