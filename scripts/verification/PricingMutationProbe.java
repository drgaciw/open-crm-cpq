import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import javax.tools.ToolProvider;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Element;

/**
 * Run in the repository root with JDK 25 after a successful Surefire run in this checkout:
 * (cd backend && ./mvnw -B -pl services/pricing-service -am -Djacoco.skip=true \
 *    -Dsurefire.failIfNoSpecifiedTests=false -Dtest=PricingFinancialPropertiesTest,CurrencyRoundingTest test)
 * java -Xmx256m scripts/verification/PricingMutationProbe.java
 *
 * Each probe compiles a single altered source in a private temporary directory.
 * Only assertion failures count as kills. Missing targets, compile errors and unexpected
 * exceptions fail the run, as do any surviving mutants. No source or service jar is overwritten.
 */
public class PricingMutationProbe {
    static final Path SERVICE = Path.of("backend/services/pricing-service").toAbsolutePath();
    static final String TEST = "com.opencrm.pricing.amendment.PricingFinancialPropertiesTest";
    static final String RAMP = "ramp/RampPeriodPricer";
    static final String RENEWAL = "renewal/RenewalUpliftResolver";

    record Change(String source, String from, String to) {}

    static final List<Change> PROBES = List.of(
            new Change(RAMP, "quantity >= 100)", "quantity > 100)"),
            new Change(RAMP, "quantity >= 500)", "quantity > 500)"),
            new Change(RAMP, "quantity >= 1000)", "quantity > 1000)"),
            new Change(RAMP, "RoundingMode.HALF_UP", "RoundingMode.DOWN"),
            new Change(RAMP, "step.getStartMonth());", "1);"),
            new Change("procedure/PricingStages", "band.floorPct())).compareTo(unitCost) < 0",
                    "band.floorPct())).compareTo(unitCost) <= 0"),
            new Change("procedure/CommercialDiscountAndFloorEvaluator", "divide(eligibleBaseUnitPrice,",
                    "divide(listUnitPrice,"),
            new Change(RENEWAL, "percentPoints.movePointLeft(2)", "percentPoints.movePointLeft(3)"),
            new Change(RENEWAL, "maxIncrease.value()), RoundingMode.FLOOR",
                    "maxIncrease.value()), RoundingMode.HALF_UP"),
            new Change("amendment/AmendmentPricePolicyService", "between(effDate, periodEnd) + 1",
                    "between(effDate, periodEnd)"),
            new Change("currency/CurrencyRounding", "amount.setScale(fractionDigitsOf(currencyCode), mode)",
                    "amount.setScale(2, mode)")
    );

    public static void main(String[] args) throws Exception {
        String cp = classpath();
        Path target = SERVICE.resolve("target").toRealPath();
        Path temp = Files.createTempDirectory(target, "financial-probes-");
        try {
            if (run(cp, null, null)) throw new AssertionError("Baseline failed");
            System.out.println("PASS unmodified baseline");
            int killed = 0;
            for (int i = 0; i < PROBES.size(); i++) {
                Change change = PROBES.get(i);
                Path output = Files.createDirectory(temp.resolve("probe-" + i));
                Path original = SERVICE.resolve("src/main/java/com/opencrm/pricing/" + change.source + ".java");
                String source = Files.readString(original);
                if (!source.contains(change.from) || source.indexOf(change.from) != source.lastIndexOf(change.from)) {
                    throw new IllegalStateException("Expected exactly one mutation target: " + change);
                }
                Path copy = output.resolve(original.getFileName());
                Files.writeString(copy, source.replace(change.from, change.to));
                int status = ToolProvider.getSystemJavaCompiler().run(null, null, null,
                        "-proc:none", "-encoding", "UTF-8", "-classpath", cp,
                        "-d", output.toString(), copy.toString());
                if (status != 0) throw new IllegalStateException("Compilation failed: " + change);
                if (run(cp, output, change)) killed++;
                else System.out.println("SURVIVED " + change);
            }
            System.out.printf("Killed %d/%d targeted mutants%n", killed, PROBES.size());
            if (killed != PROBES.size()) throw new AssertionError("Surviving financial mutation");
        } finally {
            if (!temp.toRealPath().getParent().equals(target)) throw new IllegalStateException("Unexpected output");
            try (var paths = Files.walk(temp)) {
                for (var path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    // Run the four self-contained JUnit property methods in fresh class loaders, without
    // putting altered classes in the Maven output or loading the web application.
    static boolean run(String cp, Path output, Change change) throws Exception {
        List<URL> paths = new ArrayList<>();
        if (output != null) paths.add(output.toUri().toURL());
        for (String path : cp.split(File.pathSeparator)) paths.add(Path.of(path).toUri().toURL());
        try (var loader = new URLClassLoader(paths.toArray(URL[]::new), ClassLoader.getPlatformClassLoader())) {
            if (change != null) {
                var type = loader.loadClass("com.opencrm.pricing." + change.source.replace('/', '.'));
                if (!type.getProtectionDomain().getCodeSource().getLocation().equals(paths.getFirst())) {
                    throw new AssertionError("Mutant not loaded");
                }
            }
            var tests = loader.loadClass(TEST);
            var constructor = tests.getDeclaredConstructor();
            constructor.setAccessible(true);
            int count = 0;
            for (var method : tests.getDeclaredMethods()) {
                if (java.util.Arrays.stream(method.getAnnotations())
                        .noneMatch(a -> a.annotationType().getName().equals("org.junit.jupiter.api.Test"))) continue;
                method.setAccessible(true);
                try {
                    method.invoke(constructor.newInstance());
                    count++;
                } catch (InvocationTargetException error) {
                    if (change == null || !(error.getCause() instanceof AssertionError)) throw error;
                    System.out.println("KILLED " + change + " by " + method.getName() + " " + error.getCause());
                    return true;
                }
            }
            if (count < 4) throw new AssertionError("Property tests missing");
            return false;
        }
    }

    static String classpath() throws Exception {
        var factory = DocumentBuilderFactory.newInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        Path report = SERVICE.resolve("target/surefire-reports/TEST-" + TEST + ".xml");
        var properties = factory.newDocumentBuilder().parse(report.toFile()).getElementsByTagName("property");
        for (int i = 0; i < properties.getLength(); i++) {
            Element property = (Element) properties.item(i);
            if ("java.class.path".equals(property.getAttribute("name"))) return property.getAttribute("value");
        }
        throw new IllegalStateException("Missing Surefire classpath in " + report);
    }
}
