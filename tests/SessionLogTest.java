package cn.filmflow.lab;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** Run with assertions enabled. Pass a scratch directory as the sole argument. */
public final class SessionLogTest {
    private static class Sink extends ByteArrayOutputStream {
        boolean closed;
        @Override public void close() throws IOException { closed = true; super.close(); }
        String text() { return new String(toByteArray(), StandardCharsets.UTF_8); }
    }
    private static CompletableFuture<Boolean> export(OutputStream target) {
        CompletableFuture<Boolean> done = new CompletableFuture<>();
        SessionLog.exportTo(target, done::complete);
        return done;
    }
    private static String read() throws Exception {
        Sink out = new Sink();
        boolean ok = export(out).get(10, TimeUnit.SECONDS);
        assert ok && out.closed;
        return out.text();
    }
    public static void main(String[] args) throws Exception {
        if (!SessionLogTest.class.desiredAssertionStatus()) throw new AssertionError("Use -ea");
        Path dir = Files.createTempDirectory(Path.of(args[0]), "sessionlog-test-");
        Path current = dir.resolve("filmflow.log"), prior = dir.resolve("filmflow.previous.log");
        Files.writeString(current, "prior run\n");
        SessionLog.init(dir.toFile());
        SessionLog.init(dir.toFile());
        SessionLog.event("首次测试\nsecond line");
        SessionLog.event("content://private/token");
        SessionLog.error("capture", new IOException("secret URI", new Error("sensitive")));
        Sink snapshot = new Sink();
        CompletableFuture<Boolean> saved = export(snapshot);
        SessionLog.event("later");
        assert saved.get(10, TimeUnit.SECONDS) && snapshot.closed;
        String log = snapshot.text();
        assert log.startsWith("prior run\n") && log.contains("首次测试 second line");
        assert log.contains("ERROR capture java.io.IOException at cn.filmflow.lab.SessionLogTest.main:");
        assert log.indexOf("process start") == log.lastIndexOf("process start");
        assert !log.contains("secret") && !log.contains("sensitive") && !log.contains("token");
        assert !log.contains("later") && read().contains("later");
        assert log.matches("(?s).*T\\d{2}:\\d{2}:\\d{2}\\.\\d{3}(Z|[+-]\\d{2}:\\d{2}) \\+\\d+ms .*");
        for (int batch=0;batch<2;batch++) {
            for (int i=0;i<400;i++) SessionLog.event((batch*400+i)+" "+"帧".repeat(1100));
            if (batch==0)assert read().contains("399 帧");
        }
        log = read();
        assert Files.size(current) <= 1024 * 1024 && Files.size(prior) <= 1024 * 1024;
        assert log.equals(Files.readString(prior) + Files.readString(current));
        assert !log.contains("prior run") && log.contains("799 帧");
        Sink bad = new Sink() {
            @Override public void close() throws IOException { super.close(); throw new IOException(); }
        };
        assert !export(bad).get(10, TimeUnit.SECONDS) && bad.closed;
        CompletableFuture<Boolean> cleared = new CompletableFuture<>();
        SessionLog.clear(() -> cleared.complete(true));
        assert cleared.get(10, TimeUnit.SECONDS);
        assert !Files.exists(current) && !Files.exists(prior) && read().isEmpty();
        SessionLog.event("restart");
        assert read().contains("restart");
        System.out.println("SessionLog persistence, privacy, snapshot, rotation, failed close and clear OK");
    }
}
