package ch.so.agi.solex.gretl.fetch;

import ch.so.agi.solex.bgs.BgsInput;
import ch.so.agi.solex.rrb.RrbInput;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class ExamplesTest {
    private static final Path EXAMPLES = Path.of("../docs/examples");

    @Test
    void changedDepartment() throws Exception {
        var previous = RrbInventory.read(EXAMPLES.resolve("rrb-inventory.csv")).get("2024/460");
        var current = new ObjectMapper().readValue(EXAMPLES.resolve("rrb/rrb-2024-460.json").toFile(), RrbInput.class);
        assertEquals("rrb-2024-460", current.dataset());
        assertTrue(RrbInventory.changed(previous, current));
        assertFalse(RrbInventory.changed(previous, new RrbInput(current.number(), current.date(),
                current.title(), previous.department(), current.documents())));
    }

    @Test
    void correctedHistoricalPdf() throws Exception {
        var previous = BgsInventory.read(EXAMPLES.resolve("bgs-inventory.csv")).get("711.1");
        var current = new ObjectMapper().readValue(EXAMPLES.resolve("bgs/bgs-711.1.json").toFile(), BgsInput.class);
        assertEquals("bgs-711.1", current.dataset());
        assertTrue(BgsInventory.changed(previous, current));
        var original = previous.documents().stream().filter(d -> d.url().endsWith("/12/pdf_file")).findFirst().orElseThrow();
        var restored = current.documents().stream().map(d -> d.url().equals(original.url()) ? original : d).toList();
        assertFalse(BgsInventory.changed(previous, new BgsInput(current.number(), restored)));
    }
}
