package com.simplecraft.pdfcraft.bench;

import android.app.Activity;
import android.app.Instrumentation;
import android.graphics.Bitmap;
import android.os.Build;
import android.os.Bundle;
import android.os.Debug;
import android.os.Process;
import android.os.ext.SdkExtensions;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;

/** Run only against generated, explicitly staged benchmark fixtures. */
public final class Benchmark extends Instrumentation {
    private static final int SAMPLES = 25;
    private static final String[] FIXTURES = {
            "text-small", "text-long", "multilingual", "images-scan",
            "large-images", "vector-mixed", "forms-annotations", "oversize-page", "encrypted", "truncated"
    };
    private String engine;
    private String fixture;
    private boolean quick;
    private boolean capture;

    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        engine = args == null ? "platform" : args.getString("engine", "platform");
        fixture = args == null ? "all" : args.getString("fixture", "all");
        quick = args != null && "true".equals(args.getString("quick"));
        capture = args != null && "true".equals(args.getString("capture"));
        start();
    }

    @Override public void onStart() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
        Bundle bundle = new Bundle();
        boolean nativeRunning = false;
        try {
            if (!engine.equals("platform") && !engine.equals("pdfium")) throw new IOException("Unknown benchmark engine");
            Set<String> selected = new HashSet<>(Arrays.asList(fixture.equals("all") ? FIXTURES : fixture.split(",", -1)));
            if (!Arrays.asList(FIXTURES).containsAll(selected)) throw new IOException("Unknown fixture");
            JSONObject result = new JSONObject();
            result.put("engine", engine);
            result.put("sdk", Build.VERSION.SDK_INT);
            result.put("release", Build.VERSION.RELEASE);
            result.put("build_fingerprint", Build.FINGERPRINT);
            result.put("abis", new JSONArray(Arrays.asList(Build.SUPPORTED_ABIS)));
            result.put("sdk_extension_r", Build.VERSION.SDK_INT >= 30 ? SdkExtensions.getExtensionVersion(30) : 0);
            result.put("page_size_bytes", android.system.Os.sysconf(android.system.OsConstants._SC_PAGESIZE));
            result.put("memory_before", memory());
            long start = System.nanoTime();
            if (engine.equals("pdfium")) {
                NativePdfium.start();
                nativeRunning = true;
            }
            RenderDocument.Opener open = nativeRunning ? NativePdfium::new : PlatformPdf::new;
            if (nativeRunning) result.put("native_load_and_initialize_ms", milliseconds(System.nanoTime() - start));
            File directory = new File(getTargetContext().getFilesDir(), "corpus");
            File output = new File(getTargetContext().getFilesDir(), "results");
            if (!output.isDirectory() && !output.mkdirs()) throw new IOException("Cannot create results directory");
            JSONObject results = new JSONObject();
            for (String name : FIXTURES) {
                if (!selected.contains(name)) continue;
                File input = new File(directory, name + ".pdf");
                if (!input.isFile()) continue;
                results.put(name, measureFixture(open, name, input, output));
            }
            if (results.length() == 0) throw new IOException("No generated fixtures staged");
            result.put("fixtures", results);
            if (nativeRunning) {
                NativePdfium.stop();
                nativeRunning = false;
            }
            result.put("memory_closed", memory());
            bundle.putString("stream", "\nPDFCRAFT_LAB_JSON " + result + "\n");
            finish(Activity.RESULT_OK, bundle);
        } catch (Exception | LinkageError error) {
            bundle.putString("stream", "\nPDFCRAFT_LAB_ERROR " + error.getClass().getSimpleName() + ": " + error.getMessage() + "\n");
            finish(Activity.RESULT_CANCELED, bundle);
        } finally {
            if (nativeRunning) NativePdfium.stop();
        }
    }

    private JSONObject measureFixture(RenderDocument.Opener open, String name, File file, File output) throws Exception {
        JSONObject result = new JSONObject();
        boolean encrypted = name.equals("encrypted");
        if (encrypted && engine.equals("platform") && Build.VERSION.SDK_INT < 35) {
            return result.put("skipped", "API 35 platform password adapter unavailable");
        }
        if (name.equals("truncated")) {
            try (RenderDocument ignored = open.open(file, false)) {
                return result.put("accepted", true).put("pages", ignored.pageCount());
            } catch (IOException | SecurityException error) {
                return result.put("accepted", false).put("error", error.getClass().getSimpleName());
            }
        }
        long start = System.nanoTime();
        try (RenderDocument doc = open.open(file, encrypted)) {
            result.put("first_open_ms", milliseconds(System.nanoTime() - start));
            int count = doc.pageCount();
            if (count < 1) throw new IOException("Fixture contains no pages");
            result.put("pages", count);
            result.put("memory_open", memory());
            result.put("first_render_ms", milliseconds(timedRender(doc, 0, 1024, false)));
            int samples = quick ? 5 : SAMPLES;
            int[] first = new int[samples];
            result.put("same_page", measure(doc, first, 1024, false));
            result.put("thumbnail", measure(doc, first, 192, false));
            result.put("high_resolution", measure(doc, first, 2048, false));
            result.put("tile", measure(doc, first, 1024, true));
            if (count > 1) {
                int[] sequence = new int[Math.min(samples, count)];
                for (int i = 0; i < sequence.length; i++) sequence[i] = i;
                result.put("sequential", measure(doc, sequence, 1024, false));
                Random random = new Random(71);
                for (int i = 0; i < sequence.length; i++) sequence[i] = random.nextInt(count);
                result.put("random", measure(doc, sequence, 1024, false));
            }
            if (capture) {
                RenderDocument.Frame frame = RenderDocument.Frame.fit(doc.pagePoints(0), 1024, false);
                Bitmap bitmap = frame.allocate();
                try (FileOutputStream stream = new FileOutputStream(new File(output, engine + "-" + name + ".png"))) {
                    doc.draw(0, bitmap, frame);
                    if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) throw new IOException("PNG write failed");
                } finally {
                    bitmap.recycle();
                }
            }
            result.put("memory_rendered", memory());
        }
        result.put("memory_closed", memory());
        if (name.equals("images-scan") && !quick) {
            JSONArray samples = new JSONArray();
            for (int batch = 0; batch < 5; batch++) {
                for (int i = 0; i < 20; i++) {
                    try (RenderDocument doc = open.open(file, false)) { timedRender(doc, 0, 1024, false); }
                }
                samples.put(memory());
            }
            result.put("stress_after_each_20_closes", samples);
        }
        return result;
    }

    private static long timedRender(RenderDocument doc, int page, int edge, boolean tile) throws IOException {
        long start = System.nanoTime();
        RenderDocument.Frame frame = RenderDocument.Frame.fit(doc.pagePoints(page), edge, tile);
        Bitmap bitmap = frame.allocate();
        try { doc.draw(page, bitmap, frame); }
        finally { bitmap.recycle(); }
        return System.nanoTime() - start;
    }

    private static JSONObject measure(RenderDocument doc, int[] pages, int edge, boolean tile) throws Exception {
        long[] values = new long[pages.length];
        for (int i = 0; i < values.length; i++) values[i] = timedRender(doc, pages[i], edge, tile);
        long total = 0;
        for (long time : values) total += time;
        Arrays.sort(values);
        double median = (milliseconds(values[(values.length - 1) / 2]) + milliseconds(values[values.length / 2])) / 2;
        return new JSONObject().put("n", values.length).put("min_ms", milliseconds(values[0]))
                .put("median_ms", median)
                .put("p95_ms", milliseconds(values[(int) Math.ceil(values.length * .95) - 1]))
                .put("max_ms", milliseconds(values[values.length - 1]))
                .put("pages_per_second", values.length * 1_000_000_000.0 / total);
    }

    private static JSONObject memory() throws Exception {
        Debug.MemoryInfo info = new Debug.MemoryInfo();
        Debug.getMemoryInfo(info);
        Runtime runtime = Runtime.getRuntime();
        return new JSONObject().put("pss_kib", info.getTotalPss()).put("native_pss_kib", info.nativePss)
                .put("dalvik_pss_kib", info.dalvikPss).put("native_allocated_bytes", Debug.getNativeHeapAllocatedSize())
                .put("java_used_bytes", runtime.totalMemory() - runtime.freeMemory());
    }

    private static double milliseconds(long ns) { return ns / 1_000_000.0; }
}
