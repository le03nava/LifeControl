package com.lifecontrol.api.validation;

import static org.assertj.core.api.Assertions.assertThat;

import com.lifecontrol.api.company.dto.CompanyRequest;
import com.lifecontrol.api.customer.dto.CustomerRequest;
import com.lifecontrol.api.fiscal.dto.FiscalReceiverRequest;
import com.lifecontrol.api.supplier.dto.SupplierRequest;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.RecordComponent;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Pins the RFC shape to one declaration — {@code S3} of
 * {@code odd/tasks/rfc-homoclave-last-character.md}: "No second regex is introduced: the four records keep using
 * {@code @ValidRFC}, and a test fails if a copy appears."
 *
 * <p><b>Why a source scan and not a type check.</b> Two regexes for one shape compile happily and no compiler sees
 * the duplication, so the half that cannot be a compile error is a scan: it reads the module's own
 * {@code src/main/java} — an unused copy would not survive into the bytecode — and refuses any second statement of
 * either half of this shape, the RFC's letter alphabet ({@code A-ZÑ&}) or the six-digit date run. Both signatures
 * are checked because a copy may state one without the other, and a laxer copy is exactly the kind that keeps the
 * latitud it copied while dropping the rest.</p>
 *
 * <p><b>What bounds the claim.</b> The scan sees this module's Java sources only: the two Angular form patterns are
 * a documented divergence with their own latitude ({@code D2} of the same record, which this unit deliberately
 * leaves alone), and no other module binds an RFC. A copy written as {@code [A-Za-z0-9]{12,13}} in Java would slip
 * past both signatures; it is caught the day it is written as an actual RFC, which is what the four records below
 * exist to assert.</p>
 *
 * <p><b>Two anchors keep it from passing vacuously.</b> The detector is asserted against sample lines in both
 * directions before it reads the tree — a copy must be flagged and an unrelated regex must not — and the scan must
 * find a nonempty set of sources that includes {@code RFCValidator.java} itself, so a moved or renamed source root
 * fails here instead of quietly asserting nothing.</p>
 */
@DisplayName("the RFC shape is declared once")
class RfcShapeSingleSourceTest {

    /** The file that owns the shape, relative to the module's main source root. */
    private static final Path OWNER = Path.of("src/main/java/com/lifecontrol/api/validation/RFCValidator.java");

    /** The module's main source root, relative to the module directory. */
    private static final Path MAIN_SOURCES = Path.of("src/main/java");

    /**
     * The RFC's first block: three or four letters, {@code Ñ} and {@code &} included. Written by whoever states the
     * shape, so a second copy is a second latitude.
     */
    private static final Pattern FIRST_BLOCK = Pattern.compile("A-ZÑ&|A-ZÑa-z");

    /**
     * The six-digit date run, in the spellings a Java regex actually takes: {@code \d{6}}, {@code [0-9]{6}},
     * {@code [\d]{6}} and {@code \d\d\d\d\d\d}.
     */
    private static final Pattern DATE_RUN =
            Pattern.compile("\\\\d\\{6}|\\[0-9]\\{6}|\\[\\\\d]\\{6}|\\\\d\\\\d\\\\d\\\\d\\\\d\\\\d");

    @Test
    @DisplayName("no source outside RFCValidator states the RFC's alphabet or its six-digit date run")
    void theRfcShapeIsWrittenOnce() throws IOException {
        assertThat(declaresTheShape("public class Copy { Pattern p = Pattern.compile(\"^[A-ZÑ&]{3,4}\\\\d{6}\")"))
                .as("the detector must flag a copy, or the scan below would pass on an empty rule")
                .isTrue();
        assertThat(declaresTheShape("Pattern p = Pattern.compile(\"^[A-Z]{3,4}[0-9]{6}\")"))
                .as("a copy that spells the date run another way is the same copy")
                .isTrue();
        assertThat(declaresTheShape("Pattern p = Pattern.compile(\"^\\\\d{4}-\\\\d{2}-\\\\d{2}$\")"))
                .as("a regex with nothing of the RFC in it is not a copy")
                .isFalse();

        var sources = mainSources();
        var scanned = new TreeSet<String>();
        var offenders = new TreeSet<String>();
        for (var source : sources) {
            var relative = relative(source);
            scanned.add(relative);
            if (source.equals(moduleRoot().resolve(OWNER))) {
                continue;
            }
            if (declaresTheShape(Files.readString(source))) {
                offenders.add(relative);
            }
        }

        assertThat(scanned)
                .as("the scan must read the module's sources, and must still be reading the file that owns the shape")
                .isNotEmpty()
                .contains(OWNER.toString());

        assertThat(offenders)
                .as("the four request records share RFCValidator through @ValidRFC: a second regex for the same "
                        + "shape is free to disagree with it, which is the drift odd/tasks/rfc-homoclave-last-character.md "
                        + "(S3) refuses")
                .isEmpty();
    }

    @Test
    @DisplayName("the four request records still carry @ValidRFC and no regex of their own")
    void theFourRequestRecordsCarryValidRfc() {
        var records = List.of(
                CompanyRequest.class, CustomerRequest.class, SupplierRequest.class, FiscalReceiverRequest.class);

        for (var record : records) {
            var component = rfcComponent(record);
            assertThat(component.getAnnotation(ValidRFC.class))
                    .as("%s.rfc must be validated by @ValidRFC, the tree's one shape validator", record.getSimpleName())
                    .isNotNull();
            assertThat(declaresTheShape(component.toString()))
                    .as("%s.rfc must not state a regex of its own", record.getSimpleName())
                    .isFalse();
            assertThat(fieldOf(record).getAnnotation(ValidRFC.class))
                    .as(
                            "%s.rfc must carry the constraint where bean validation reads it, not only on the record "
                                    + "component",
                            record.getSimpleName())
                    .isNotNull();
        }
    }

    /** Whether one source (or one line) states either half of the RFC shape. */
    private static boolean declaresTheShape(String text) {
        return FIRST_BLOCK.matcher(text).find() || DATE_RUN.matcher(text).find();
    }

    private static RecordComponent rfcComponent(Class<?> record) {
        for (var component : record.getRecordComponents()) {
            if (component.getName().equals("rfc")) {
                return component;
            }
        }
        throw new AssertionError(record.getName() + " declares no rfc component");
    }

    private static Field fieldOf(Class<?> record) {
        try {
            return record.getDeclaredField("rfc");
        } catch (NoSuchFieldException e) {
            throw new AssertionError(record.getName() + " declares no rfc field", e);
        }
    }

    private static List<Path> mainSources() throws IOException {
        try (Stream<Path> walk = Files.walk(moduleRoot().resolve(MAIN_SOURCES))) {
            return walk.filter(path -> path.toString().endsWith(".java"))
                    .filter(Files::isRegularFile)
                    .toList();
        }
    }

    /**
     * The module directory, found by walking up from the working directory: Gradle runs a test with the module as
     * {@code user.dir}, and an IDE may run it from the repository root.
     */
    private static Path moduleRoot() {
        var start = Path.of("").toAbsolutePath().normalize();
        for (var candidate = start; candidate != null; candidate = candidate.getParent()) {
            if (Files.isDirectory(candidate.resolve(MAIN_SOURCES.resolve("com/lifecontrol/api")))) {
                return candidate;
            }
        }
        throw new IllegalStateException("Module root not found from " + start + ": no " + MAIN_SOURCES);
    }

    private static String relative(Path file) {
        return moduleRoot().relativize(file).toString();
    }
}
