// Example for coloring: ťhě břówň hořsé 🐎
/** Documentation comment of the class. */
public class Sample {
    private int total = 0x1F;

    int addUp(int a, int b) {
        for (int i = 0; i < b; i++) {
            if (i % 2 == 0) {
                a += 1; /* inside */
            }
        }
        return a + total;
    }

    static void report(String text) {
        System.out.println("Šaid: \"" + text + "\" // not a comment");
    }

    public static void main(String[] args) {
        char quote = '"';
        report("áwfully /* not this one */ " + quote + new Sample().addUp(1, 4));
    }
}
