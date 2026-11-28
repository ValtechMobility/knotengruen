import io.github.valtechmobility.knotengruen.core.model.JsNumberFormatKt;
import java.io.BufferedReader;
import java.io.FileReader;

/** Runs core-model's formatJsNumber over js-number-corpus.txt on the device (js-number-device-check.sh). */
public final class JsNumberCheck {
    public static void main(String[] args) throws Exception {
        int total = 0;
        int failed = 0;
        try (BufferedReader in = new BufferedReader(new FileReader(args[0]))) {
            for (String line; (line = in.readLine()) != null; ) {
                if (line.isEmpty()) continue;
                String[] parts = line.split(" ");
                double d = Double.longBitsToDouble(Long.parseUnsignedLong(parts[0], 16));
                String actual = JsNumberFormatKt.formatJsNumber(d);
                total++;
                if (!actual.equals(parts[1])) {
                    failed++;
                    if (failed <= 20) System.out.println("DIFF " + parts[0] + " js=" + parts[1] + " kmp=" + actual);
                }
            }
        }
        System.out.println("platform Double.toString(1e23)=" + Double.toString(1e23));
        System.out.println((failed == 0 ? "PASS" : "FAIL") + ": " + (total - failed) + "/" + total + " match JS");
        System.exit(failed == 0 ? 0 : 1);
    }
}
