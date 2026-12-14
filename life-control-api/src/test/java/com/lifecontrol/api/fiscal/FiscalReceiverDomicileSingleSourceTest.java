package com.lifecontrol.api.fiscal;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Pins the two generic receiver RFCs to one owner — {@code S4} and decision {@code D1} of
 * {@code odd/tasks/generic-receiver-domicile.md} (issue {@code #1112}): the pair lives beside the rule that
 * compares a generic receiver's postal code with the place of issue, and a test fails if either literal appears
 * in another production source.
 *
 * <p><b>Why a source scan and not a type check.</b> Two copies of the same RFC literal compile happily and no
 * compiler sees the duplication, so the half that cannot be a compile error is a scan: it reads the module's own
 * {@code src/main/java} and refuses either literal anywhere outside its owner. The comparison is case-insensitive
 * because an RFC's case is a spelling and a lowercase copy is the same duplicate.</p>
 *
 * <p><b>Why the pair is not a constant in {@code PersonaFiscal}.</b> That enum states in its javadoc that no
 * constant and no branch exists for "público en general" and maps by RFC length only ({@code D1}); adding the
 * literals there would contradict the sentence this tree ships. Its javadoc references the generic RFCs by concept
 * instead of repeating the literals.</p>
 *
 * <p><b>Two anchors keep it from passing vacuously.</b> The detector is asserted against sample lines in both
 * directions before it reads the tree — a copy must be flagged and an unrelated RFC must not — and the scan must
 * find a nonempty set of sources that includes the owner itself, so a moved or renamed source root fails here
 * instead of quietly asserting nothing.</p>
 */
@DisplayName("the generic receiver RFC pair is declared once")
class FiscalReceiverDomicileSingleSourceTest {

    /** The file that owns the pair, relative to the module's main source root. */
    private static final Path OWNER =
            Path.of("src/main/java/com/lifecontrol/api/fiscal/service/FiscalDocumentSnapshotWriter.java");

    /** The module's main source root, relative to the module directory. */
    private static final Path MAIN_SOURCES = Path.of("src/main/java");

    /** Either generic RFC literal, in any spelling. */
    private static final Pattern GENERIC_RFC = Pattern.compile("XAXX010101000|XEXX010101000", Pattern.CASE_INSENSITIVE);

    @Test
    @DisplayName("no source outside the snapshot writer states either generic receiver RFC")
    void theGenericReceiverRfcPairIsWrittenOnce() throws IOException {
        assertThat(
                        declaresEitherGenericRfc(
                                "private static final Set<String> GENERIC_RFCS = Set.of(\"XAXX010101000\", \"XEXX010101000\");"))
                .as("the detector must flag a copy, or the scan below would pass on an empty rule")
                .isTrue();
        assertThat(declaresEitherGenericRfc("String rfc = \"xexx010101000\";"))
                .as("a lowercase copy is the same literal")
                .isTrue();
        assertThat(declaresEitherGenericRfc("String rfc = \"AAA010101AAA\";"))
                .as("an unrelated RFC is not a copy")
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
            if (declaresEitherGenericRfc(Files.readString(source))) {
                offenders.add(relative);
            }
        }

        assertThat(scanned)
                .as("the scan must read the module's sources, and must still be reading the file that owns the pair")
                .isNotEmpty()
                .contains(OWNER.toString());

        assertThat(offenders)
                .as("the two generic receiver RFCs have one owner beside the domicile rule (D1); a second copy is "
                        + "free to disagree with it, which odd/tasks/generic-receiver-domicile.md (S4) refuses")
                .isEmpty();
    }

    /** Whether one source (or one line) states either generic receiver RFC. */
    private static boolean declaresEitherGenericRfc(String text) {
        return GENERIC_RFC.matcher(text).find();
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
