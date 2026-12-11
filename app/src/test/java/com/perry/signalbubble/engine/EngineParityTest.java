package com.perry.signalbubble.engine;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Compares the Java engine with saved outputs of the Python engine (signal_engine.py) on 4 synthetic series.
 *  Runs as a JUnit test in Gradle and also as `java EngineParityTest` on a plain JVM. */
public class EngineParityTest {
    static List<Engine.Bar> readCsv(InputStream in) throws IOException {
        List<Engine.Bar> out = new ArrayList<>();
        BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        for (String line; (line = br.readLine()) != null; ) {
            String[] p = line.split(",", -1);
            long ts = java.time.LocalDateTime.parse(p[0].replace(" ", "T")).toEpochSecond(java.time.ZoneOffset.UTC) * 1000;
            out.add(new Engine.Bar(ts, Double.parseDouble(p[1]), Double.parseDouble(p[2]), Double.parseDouble(p[3]), Double.parseDouble(p[4]),
                    p[5].isEmpty() ? Double.NaN : Double.parseDouble(p[5])));
        }
        return out;
    }

    public static int run() throws IOException {
        int total = 0, bad = 0, trades = 0;
        for (int seed = 1; seed <= 4; seed++) {
            Engine.Features f = Engine.features(Engine.clean(readCsv(res("data_" + seed + ".csv"))));
            BufferedReader br = new BufferedReader(new InputStreamReader(res("expected_" + seed + ".tsv"), StandardCharsets.UTF_8));
            String kind = br.readLine();
            for (String line; (line = br.readLine()) != null; ) {
                String[] p = line.split("\t", -1);
                int t = Integer.parseInt(p[0]);
                Engine.Call c = Engine.decide(f, t, kind);
                total++; if (!p[1].equals("NO TRADE")) trades++;
                boolean ok = c.call.equals(p[1]) && c.score == Integer.parseInt(p[2]) && (c.setup == null ? "" : c.setup).equals(p[3])
                        && (p[4].isEmpty() || Math.abs(c.stop - Double.parseDouble(p[4])) < 1e-9 * Math.abs(Double.parseDouble(p[4])))
                        && String.join(" | ", c.reasons).equals(p[5]);
                if (!ok) { bad++; if (bad <= 5) System.out.println("MISMATCH seed " + seed + " t " + t + "\n py " + line + "\n java " + c.call + " " + c.score + " " + c.setup + " " + c.stop + " " + c.reasons); }
            }
        }
        System.out.println("compared " + total + " candles (" + trades + " BUY/SELL calls): " + bad + " mismatches");
        return bad;
    }
    static InputStream res(String name) throws FileNotFoundException {
        InputStream in = EngineParityTest.class.getClassLoader().getResourceAsStream(name);
        return in != null ? in : new FileInputStream(name);
    }

    @org.junit.Test public void matchesPythonEngine() throws IOException { org.junit.Assert.assertEquals(0, run()); }

    public static void main(String[] a) throws IOException { System.exit(run() == 0 ? 0 : 1); }
}
