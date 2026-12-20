package cn.filmflow.lab;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.PowerManager;
import android.os.Process;
import android.os.SystemClock;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** One sampler per session, called serially on a worker, never on the GL thread. */
final class DeviceStats {
    private static final String NA = "—";
    private static final int MISSING = Integer.MIN_VALUE;
    private static final Pattern BUSY = Pattern.compile("([0-9]{1,3})\\s*%?");
    private static File gpuBusy = new File("/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage");
    private final Context app;
    private final PowerManager power;
    private final IntentFilter batteryFilter = new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
    private long lastWall, lastCpu;

    DeviceStats(Context app) {
        this.app = app.getApplicationContext();
        power = this.app.getSystemService(PowerManager.class);
        lastWall = SystemClock.elapsedRealtime();
        lastCpu = Process.getElapsedCpuTime();
    }

    private static String read(File file) {
        try (FileInputStream input = new FileInputStream(file)) {
            byte[] buf = new byte[80];
            int n = input.read(buf);
            if (n > 0 && n < buf.length) return new String(buf, 0, n, StandardCharsets.US_ASCII).trim();
        } catch (IOException | SecurityException ignored) { }
        return null;
    }

    static int parseGpu(String raw) {
        Matcher value = BUSY.matcher(raw);
        if (!value.matches()) return MISSING;
        int percent = Integer.parseInt(value.group(1));
        return percent <= 100 ? percent : MISSING;
    }

    private static synchronized int gpuPercent() {
        if (gpuBusy == null) return MISSING;
        String raw = read(gpuBusy);
        if (raw == null) {
            gpuBusy = null; // Don't retry a missing or blocked node across sessions.
            return MISSING;
        }
        return parseGpu(raw);
    }

    private static String thermalLabel(int status) {
        switch (status) {
            case PowerManager.THERMAL_STATUS_NONE: return "正常";
            case PowerManager.THERMAL_STATUS_LIGHT: return "轻微";
            case PowerManager.THERMAL_STATUS_MODERATE: return "中等";
            case PowerManager.THERMAL_STATUS_SEVERE: return "严重";
            case PowerManager.THERMAL_STATUS_CRITICAL: return "临界";
            case PowerManager.THERMAL_STATUS_EMERGENCY: return "紧急";
            case PowerManager.THERMAL_STATUS_SHUTDOWN: return "即将关机";
            default: return NA;
        }
    }

    private static String number(double value) {
        return Double.isFinite(value) ? String.format(Locale.ROOT, "%.1f", value) : NA;
    }

    private static String unit(String value, String suffix) {
        return NA.equals(value) ? NA : value + suffix;
    }

    HudMetrics.Hardware sample() {
        long started=System.nanoTime();
        long wall = SystemClock.elapsedRealtime(), cpu = Process.getElapsedCpuTime();
        // Single-core basis: multiple busy threads can legitimately exceed 100%.
        double usage = wall - lastWall >= 250 && cpu >= lastCpu && lastCpu >= 0
                ? 100.0 * (cpu - lastCpu) / (wall - lastWall) : Double.NaN;
        lastWall = wall;
        lastCpu = cpu;
        int gpu = gpuPercent();
        int thermal = -1, temp = MISSING;
        try {
            // Query the sticky system broadcast without retaining a receiver.
            Intent i = app.registerReceiver(null, batteryFilter);
            if (i != null) temp = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, MISSING);
        } catch (RuntimeException ignored) { }
        try {
            if (power != null) thermal = power.getCurrentThermalStatus();
        } catch (RuntimeException ignored) { }
        String cpuText = number(usage), gpuText = gpu == MISSING ? NA : Integer.toString(gpu);
        String tempText = temp < -300 || temp > 900 ? NA : number(temp / 10.0);
        SessionLog.event("device cpu_process_single_pct=" + cpuText + " gpu_busy_pct=" + gpuText
                + " thermal_status=" + thermal + " battery_c=" + tempText+" sampleUs="+(System.nanoTime()-started)/1000);
        String gpuLabel=unit(gpuText,"%");
        return new HudMetrics.Hardware(gpuLabel, "进程 CPU " + unit(cpuText, "%") + "\nGPU " + gpuLabel
                + "\n电池温度 " + unit(tempText, "℃") + "\n热状态 " + thermalLabel(thermal));
    }
}
