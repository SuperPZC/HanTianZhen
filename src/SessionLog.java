package cn.filmflow.lab;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/** Private, local diagnostics. Callers supply fixed labels and measurements only. */
final class SessionLog {
    private SessionLog() {}
    private static final int LIMIT = 1024 * 1024;
    private static final long START = System.nanoTime();
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern(
            "uuuu-MM-dd'T'HH:mm:ss.SSSXXX", Locale.ROOT).withZone(ZoneId.systemDefault());
    private static final Pattern PRIVATE = Pattern.compile(
            "(?i)://|\\b(?:content|file|data|mailto|https?):|(?:[/\\\\][^/\\\\\\s]+){2}");
    private static final Pattern CONTROL = Pattern.compile("[\\p{Cntrl}\\u2028\\u2029]+");
    private static final ExecutorService WRITER = worker("FilmLog");
    private static final ExecutorService EXPORTER = worker("FilmExport");
    private static final AtomicInteger pending = new AtomicInteger();
    private static final AtomicInteger skipped = new AtomicInteger();
    // Accessed by WRITER only. Reopening a session never truncates the last one.
    private static File current, previous;
    private static boolean writeFailed;

    private static ExecutorService worker(String name) {
        return Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, name);
            t.setDaemon(true);
            return t;
        });
    }

    static void init(File directory) {
        if (directory == null) return;
        long wall = System.currentTimeMillis(), relative = elapsed();
        WRITER.execute(() -> {
            File file = new File(directory, "filmflow.log");
            if (file.equals(current)) return;
            current = file;
            previous = new File(directory, "filmflow.previous.log");
            writeFailed = false;
            append(wall, relative, "--- process start ---", false);
        });
    }

    private static long elapsed() { return (System.nanoTime() - START) / 1_000_000; }

    private static String clean(String text) {
        if (text == null) return "-";
        if (text.length() > 2048) text = text.substring(0, 2048);
        if (PRIVATE.matcher(text).find()) return "[redacted]";
        return CONTROL.matcher(text).replaceAll(" ");
    }

    static void event(String text) {
        // Never stall the rendering thread or let per-frame events accumulate.
        if (pending.incrementAndGet() > 512) {
            pending.decrementAndGet();
            skipped.incrementAndGet();
            return;
        }
        // Leave regex filtering off the EGL and UI threads. Bound queued text
        // here; the writer still redacts it before any file operation.
        enqueue(text!=null && text.length()>2048?text.substring(0,2048):text, false);
    }

    static void error(String stage, Throwable e) {
        StringBuilder line = new StringBuilder("ERROR ").append(clean(stage));
        if (e != null) {
            line.append(' ').append(e.getClass().getName());
            StackTraceElement[] trace = e.getStackTrace();
            for (int i = 0; i < Math.min(4, trace.length); i++) {
                StackTraceElement f = trace[i];
                line.append(" at ").append(clean(f.getClassName())).append('.')
                        .append(clean(f.getMethodName())).append(':').append(f.getLineNumber());
            }
        }
        // Never log getMessage(), toString(), causes or source filenames.
        enqueue(line.toString(), true);
    }

    private static void enqueue(String line, boolean critical) {
        long wall = System.currentTimeMillis(), relative = elapsed();
        WRITER.execute(() -> {
            try { append(wall, relative, critical?line:clean(line), critical); }
            finally { if (!critical) pending.decrementAndGet(); }
        });
    }

    private static void append(long wall, long relative, String line, boolean critical) {
        if (current == null) return;
        int lost = skipped.getAndSet(0);
        String prefix = TIME.format(Instant.ofEpochMilli(wall)) + " +" + relative + "ms "
                + (lost > 0 ? "[dropped=" + lost + "] " : "")
                + (writeFailed ? "[earlier write failed] " : "");
        byte[] bytes = (prefix + line + "\n").getBytes(StandardCharsets.UTF_8);
        try {
            if (current.length() + bytes.length > LIMIT) {
                Files.move(current.toPath(), previous.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            // No in-memory buffered tail to lose on a process crash.
            try (FileOutputStream sink = new FileOutputStream(current, true)) {
                sink.write(bytes);
                if (critical) sink.getFD().sync();
            }
            writeFailed = false;
        } catch (IOException | RuntimeException ex) {
            writeFailed = true;
        }
    }

    static void exportTo(OutputStream out, Consumer<Boolean> done) {
        WRITER.execute(() -> {
            ByteArrayOutputStream snapshot = new ByteArrayOutputStream();
            boolean ok = false;
            try {
                if (current != null) {
                    for (File f : new File[]{previous, current}) {
                        if (f.isFile()) Files.copy(f.toPath(), snapshot);
                    }
                    ok = true;
                }
            } catch (IOException | RuntimeException ignored) { }
            // A slow document provider must not block diagnostic writes.
            final boolean readable = ok;
            EXPORTER.execute(() -> {
                boolean success = false;
                try (OutputStream target = out) {
                    if (readable && target != null) {
                        snapshot.writeTo(target);
                        target.flush();
                        success = true;
                    }
                } catch (IOException | RuntimeException ex) { success = false; }
                if (done != null) done.accept(success);
            });
        });
    }

    static void clear(Runnable done) {
        WRITER.execute(() -> {
            writeFailed = false;
            for (File f : new File[]{previous, current}) {
                try { if (f != null) Files.deleteIfExists(f.toPath()); }
                catch (IOException | RuntimeException ignored) { writeFailed = true; }
            }
            if (done != null) done.run();
        });
    }
}
