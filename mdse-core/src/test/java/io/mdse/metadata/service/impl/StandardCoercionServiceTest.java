package io.mdse.metadata.service.impl;

import io.mdse.metadata.exception.CoercionException;
import org.junit.jupiter.api.Test;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class StandardCoercionServiceTest {
    
    private final StandardCoercionService service = new StandardCoercionService();
    
    @Test
    void readsDates() {
        Date expected = Date.valueOf("2026-12-30");
        assertEquals(expected, service.coerce("2026-12-30", Date.class));
        assertEquals(expected, service.coerce(LocalDate.of(2026, 12, 30), Date.class));
        assertEquals(expected, service.coerce(Timestamp.valueOf("2026-12-30 23:59:00"), Date.class));
        assertThrows(CoercionException.class, () -> service.coerce("tomorrow", Date.class));
    }
    
    @Test
    void readsTimesWithASpaceOrAT() {
        Timestamp expected = Timestamp.valueOf("2026-12-30 10:15:00");
        assertEquals(expected, service.coerce("2026-12-30 10:15:00", Timestamp.class));
        assertEquals(expected, service.coerce("2026-12-30T10:15", Timestamp.class));
        assertThrows(CoercionException.class, () -> service.coerce("2026-12-30Tsoon", Timestamp.class));
    }
}
