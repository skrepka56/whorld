package dev.skrepka56.whorld;

import static org.junit.jupiter.api.Assertions.*;

import java.util.HashSet;
import org.junit.jupiter.api.Test;

class DoorGridTest {
    @Test void distinctSlotsHaveAirAroundThem() {
        var seen = new HashSet<DoorGrid.Column>();
        for (int i = 0; i < 50_000; i++) {
            var c = DoorGrid.column(i);
            assertTrue(seen.add(c));
            assertTrue((c.x() & 15) >= 2 && (c.x() & 15) <= 13);
            assertTrue((c.z() & 15) >= 2 && (c.z() & 15) <= 13);
        }
        assertEquals(new DoorGrid.Column(8, 8), DoorGrid.column(0));
    }

    @Test void everyPadFitsIntoTheBorder() {
        assertEquals(10_000, DoorGrid.WIDTH);
        for (int i = 0; i < DoorGrid.MAX_SLOTS; i++) {
            var c = DoorGrid.column(i);
            if (Math.abs(c.x()) >= 4998 || Math.abs(c.z()) >= 4998) fail("Outside at " + i);
        }
        assertThrows(IllegalArgumentException.class, () -> DoorGrid.column(DoorGrid.MAX_SLOTS));
    }

    @Test void namesAreCaseSensitiveAndNormalized() {
        for (String ordinary : new String[]{null, "", "  ", "дВеРь ", "door", "\n"}) {
            assertEquals("", DoorNames.key(ordinary));
        }
        assertEquals("Шахта", DoorNames.key(" Шахта "));
        assertNotEquals(DoorNames.key("Дом"), DoorNames.key("дом"));
        assertEquals("Ёж", DoorNames.key("Е\u0308ж"));
        assertEquals("../дом:2", DoorNames.key("../дом:2"));
    }
}
